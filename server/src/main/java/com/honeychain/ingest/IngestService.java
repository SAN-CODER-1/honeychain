package com.honeychain.ingest;

import com.honeychain.common.DeviceAuthService;
import com.honeychain.common.DeviceAuthService.Device;
import com.honeychain.device.DeviceEventService;
import com.honeychain.device.DeviceProvisioningService;
import com.honeychain.ingest.IngestDtos.HealthRequest;
import com.honeychain.ingest.IngestDtos.HeartbeatRequest;
import com.honeychain.ingest.IngestDtos.HeartbeatResponse;
import com.honeychain.ingest.IngestDtos.ReadingRequest;
import com.honeychain.ratelimit.RateLimitDecision;
import com.honeychain.ratelimit.RateLimitExceededException;
import com.honeychain.ratelimit.RateLimitProperties;
import com.honeychain.ratelimit.RateLimitService;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IngestService {

    private static final int HEARTBEAT_SECONDS = 30;

    private final JdbcClient jdbc;
    private final DeviceAuthService auth;
    private final DeviceProvisioningService provisioning;
    private final DeviceEventService events;
    private final RateLimitService rateLimiter;
    private final RateLimitProperties rateLimitProperties;

    public IngestService(JdbcClient jdbc, DeviceAuthService auth,
                         DeviceProvisioningService provisioning,
                         DeviceEventService events,
                         RateLimitService rateLimiter,
                         RateLimitProperties rateLimitProperties) {
        this.jdbc = jdbc;
        this.auth = auth;
        this.provisioning = provisioning;
        this.events = events;
        this.rateLimiter = rateLimiter;
        this.rateLimitProperties = rateLimitProperties;
    }

    @Transactional(noRollbackFor = org.springframework.web.server.ResponseStatusException.class)
    public void recordReading(ReadingRequest r, String token) {
        Device d = auth.authenticate(r.deviceCode(), token);
        enforceDeviceRateLimit(d);
        Timestamp at = validatedRecordedAt(r.recordedAt());

        BigDecimal maxCapacity = maxCapacityForHive(d.hiveId());
        try {
            validateWeight(r.weightKg(), maxCapacity);
        } catch (org.springframework.web.server.ResponseStatusException ex) {
            recordWeightAnomaly(d.hiveId(), d.id(), r.weightKg(), maxCapacity, ex.getReason(), at);
            throw ex;
        }

        int inserted = jdbc.sql("""
                INSERT INTO public.sensor_readings
                    (device_id, hive_id, temperature, humidity, weight_kg, door_open, recorded_at,
                     message_id, sequence)
                VALUES (:dev, :hive, :t, :h, :w, :door, :at, :msg, :seq)
                ON CONFLICT DO NOTHING
                """)
                .param("dev", d.id()).param("hive", d.hiveId())
                .param("t", r.temperature()).param("h", r.humidity())
                .param("w", r.weightKg()).param("door", r.doorOpen())
                .param("at", at).param("msg", r.messageId()).param("seq", r.sequence())
                .update();

        // Duplicate/replayed readings must not mutate hive weight, device state or door events.
        if (inserted == 0) {
            return;
        }

        // Reconcile the hive's managed weight with the accepted sensor reading. A fresh
        // reading replaces the harvest-adjusted value only when it is physically valid;
        // the harvest adjustment audit trail is preserved separately. Older buffered
        // readings must never overwrite a newer recorded weight.
        if (r.weightKg() != null) {
            jdbc.sql("""
                    UPDATE public.hives
                    SET current_weight_kg = CAST(:w AS numeric),
                        weight_updated_at = CAST(:at AS timestamptz),
                        weight_source = 'sensor',
                        updated_at = now()
                    WHERE id = CAST(:h AS uuid)
                      AND (weight_updated_at IS NULL OR weight_updated_at <= CAST(:at AS timestamptz))
                    """)
                    .param("w", r.weightKg()).param("at", at).param("h", d.hiveId())
                    .update();
        }

        touchTelemetry(d);
        provisioning.activateOnFirstReading(d.id());
        events.recordIfNoRecent(d.id(), "TELEMETRY_RECEIVED", 300, "backend", "info",
                "Telemetry received from device.", Map.of("device_code", r.deviceCode()), r.deviceCode(), d.hiveId());

        if (r.doorOpen() != null) {
            detectDoorTransition(d, r.doorOpen(), at);
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordWeightAnomaly(UUID hiveId, UUID deviceId, BigDecimal weight, BigDecimal maxCapacity,
                                    String reason, Timestamp occurredAt) {
        jdbc.sql("""
                INSERT INTO public.hive_events
                    (hive_id, event_type, description, event_data, source, occurred_at)
                VALUES (CAST(:hive AS uuid), 'WEIGHT_ANOMALY',
                        'Sensor weight reading flagged as physically invalid.',
                        jsonb_build_object(
                            'weight_kg', CAST(:w AS numeric),
                            'max_capacity_kg', CAST(:c AS numeric),
                            'device_id', CAST(:dev AS text),
                            'reason', CAST(:reason AS text)),
                        'device', CAST(:at AS timestamptz))
                """)
                .param("hive", hiveId)
                .param("dev", deviceId.toString())
                .param("w", weight)
                .param("c", maxCapacity)
                .param("reason", reason == null ? "Invalid hive weight reading" : reason)
                .param("at", occurredAt)
                .update();
    }

    public static void validateWeight(BigDecimal weight, BigDecimal maxCapacity) {
        if (weight == null) {
            return;
        }
        if (!Double.isFinite(weight.doubleValue()) || weight.compareTo(BigDecimal.ZERO) < 0) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "Sensor weight must be a finite, non-negative value");
        }
        if (maxCapacity != null && weight.compareTo(maxCapacity) > 0) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "Sensor weight " + weight + " kg exceeds the configured hive capacity of "
                            + maxCapacity + " kg");
        }
    }

    /**
     * A device with a broken RTC must not be able to write timestamps far in the future,
     * because those readings would permanently win "latest reading" queries even after
     * the clock is corrected. Small positive skew is tolerated; past timestamps are
     * accepted so buffered offline readings can still be uploaded.
     */
    static Timestamp validatedRecordedAt(Instant recordedAt) {
        Instant value = recordedAt != null ? recordedAt : Instant.now();
        if (value.isAfter(Instant.now().plusSeconds(300))) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "recorded_at cannot be more than 5 minutes in the future");
        }
        return Timestamp.from(value);
    }

    private BigDecimal maxCapacityForHive(UUID hiveId) {
        return jdbc.sql("""
                SELECT COALESCE(max_capacity_kg, 60) AS max_capacity_kg
                FROM public.hives
                WHERE id = :hive
                """)
                .param("hive", hiveId)
                .query(BigDecimal.class)
                .optional()
                .orElse(new BigDecimal("60"));
    }

    @Transactional
    public void recordHealth(HealthRequest h, String token) {
        Device d = auth.authenticate(h.deviceCode(), token);
        enforceDeviceRateLimit(d);
        Timestamp at = validatedRecordedAt(h.recordedAt());

        int inserted = jdbc.sql("""
                INSERT INTO public.device_health
                    (device_id, battery_voltage, wifi_rssi, battery_percentage,
                     signal_strength, uptime_seconds, device_status, recorded_at)
                VALUES (:dev, :bv, :rssi, :bp, :sig, :up, :st, :at)
                ON CONFLICT (device_id, recorded_at) DO NOTHING
                """)
                .param("dev", d.id()).param("bv", h.batteryVoltage()).param("rssi", h.wifiRssi())
                .param("bp", h.batteryPercentage()).param("sig", h.signalStrength())
                .param("up", h.uptimeSeconds()).param("st", h.deviceStatus()).param("at", at)
                .update();

        // Replayed/duplicate health snapshots must not refresh connectivity state or emit events.
        if (inserted == 0) {
            return;
        }

        touchHeartbeat(d);
        events.recordIfNoRecent(d.id(), "DEVICE_HEALTH_UPDATED", 300, "backend", "info",
                "Device health snapshot received.", Map.of("device_code", h.deviceCode()), h.deviceCode(), d.hiveId());
    }

    @Transactional
    public HeartbeatResponse heartbeat(HeartbeatRequest req, String token) {
        Device d = auth.authenticate(req.deviceCode(), token);
        enforceDeviceRateLimit(d);
        touchHeartbeat(d);
        provisioning.activateOnFirstReading(d.id());
        // Do not record an event for every heartbeat; record a sparse liveness marker.
        events.recordIfNoRecent(d.id(), "HEARTBEAT_RECEIVED", 300, "backend", "info",
                "Authenticated heartbeat received.", Map.of(
                        "device_code", req.deviceCode(),
                        "firmware_version", req.firmwareVersion() == null ? "" : req.firmwareVersion()
                ), req.deviceCode(), d.hiveId());
        return new HeartbeatResponse("ok", Instant.now(), HEARTBEAT_SECONDS);
    }

    /**
     * Per-device ingest limit. Enforced after token authentication so devices behind one farm NAT
     * do not exhaust a shared IP bucket, and one misbehaving device cannot starve the others.
     */
    private void enforceDeviceRateLimit(Device d) {
        RateLimitDecision decision = rateLimiter.check(
                "ingest-device", d.id().toString(), rateLimitProperties.getIngestPerDevice());
        if (!decision.allowed()) {
            throw new RateLimitExceededException(decision);
        }
    }

    private void touchTelemetry(Device d) {
        recordConnectionIfNeeded(d);
        // Only mark connected when the device is in an active provisioning state.
        // Revoked/removed devices must never be resurrected by late telemetry.
        jdbc.sql("""
                UPDATE public.devices
                SET last_seen_at = NOW(),
                    last_telemetry_at = NOW(),
                    status = CASE
                        WHEN provisioning_status = 'revoked' THEN status
                        WHEN status IN ('inactive', 'offline') THEN 'active'
                        ELSE status
                    END
                WHERE id = :id
                  AND (provisioning_status IS NULL OR provisioning_status <> 'revoked')
                """).param("id", d.id()).update();
    }

    private void touchHeartbeat(Device d) {
        recordConnectionIfNeeded(d);
        jdbc.sql("""
                UPDATE public.devices
                SET last_seen_at = NOW(),
                    last_heartbeat_at = NOW(),
                    status = CASE
                        WHEN provisioning_status = 'revoked' THEN status
                        WHEN status IN ('inactive', 'offline') THEN 'active'
                        ELSE status
                    END
                WHERE id = :id
                  AND (provisioning_status IS NULL OR provisioning_status <> 'revoked')
                """).param("id", d.id()).update();
    }

    private void recordConnectionIfNeeded(Device d) {
        Boolean wasOffline = jdbc.sql("""
                SELECT (last_seen_at IS NULL OR last_seen_at < now() - interval '2 minutes')
                FROM public.devices WHERE id = :id
                """)
                .param("id", d.id())
                .query(Boolean.class)
                .optional()
                .orElse(true);
        if (Boolean.TRUE.equals(wasOffline)) {
            String type = jdbc.sql("SELECT CASE WHEN last_seen_at IS NULL THEN 'DEVICE_CONNECTED' ELSE 'DEVICE_RECONNECTED' END FROM public.devices WHERE id = :id")
                    .param("id", d.id()).query(String.class).optional().orElse("DEVICE_CONNECTED");
            events.record(d.id(), null, d.hiveId(), type, "backend", "info",
                    "Device communication resumed (authenticated request received).",
                    Map.of("source", "ingest"));
        }
    }

    /**
     * Uses device_state to close the previous open event and insert a new one.
     * If the door is still closed after a previous open, we close the open record.
     */
    private void detectDoorTransition(Device d, boolean doorOpen, Timestamp at) {
        // Buffered readings can arrive out of order. Only the most recent reading may
        // drive the door state machine; otherwise an old buffered sample could reopen
        // a door that a newer sample already reported closed.
        Boolean hasNewer = jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM public.sensor_readings
                    WHERE device_id = :d AND recorded_at > :at
                )
                """)
                .param("d", d.id()).param("at", at)
                .query(Boolean.class).optional().orElse(false);
        if (Boolean.TRUE.equals(hasNewer)) {
            return;
        }

        var prev = jdbc.sql("SELECT last_door_open FROM public.device_state WHERE device_id = :d")
                .param("d", d.id()).query(Boolean.class).optional();

        boolean wasOpen = prev.orElse(false);

        // upsert device_state
        jdbc.sql("""
                INSERT INTO public.device_state (device_id, last_door_open, updated_at)
                VALUES (:d, :open, NOW())
                ON CONFLICT (device_id) DO UPDATE SET last_door_open = :open, updated_at = NOW()
                """).param("d", d.id()).param("open", doorOpen).update();

        // opening edge: false -> true
        if (doorOpen && !wasOpen) {
            jdbc.sql("""
                    INSERT INTO public.hive_openings (hive_id, device_id, opening_type, opened_at)
                    VALUES (:h, :d, 'manual', :at)
                    """).param("h", d.hiveId()).param("d", d.id()).param("at", at).update();
        }

        // closing edge: true -> false -> close the last open interval
        if (!doorOpen && wasOpen) {
            jdbc.sql("""
                    UPDATE public.hive_openings
                    SET closed_at = :at,
                        duration_seconds = EXTRACT(EPOCH FROM (:at::timestamptz - opened_at))::int
                    WHERE id = (
                        SELECT id FROM public.hive_openings
                        WHERE hive_id = :h AND closed_at IS NULL
                        ORDER BY opened_at DESC LIMIT 1
                    )
                    """).param("at", at).param("h", d.hiveId()).update();
        }
    }
}
