package com.honeychain.ingest;

import com.honeychain.common.DeviceAuthService;
import com.honeychain.common.DeviceAuthService.Device;
import com.honeychain.device.DeviceProvisioningService;
import com.honeychain.ingest.IngestDtos.HealthRequest;
import com.honeychain.ingest.IngestDtos.ReadingRequest;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.util.UUID;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IngestService {

    private final JdbcClient jdbc;
    private final DeviceAuthService auth;
    private final DeviceProvisioningService provisioning;

    public IngestService(JdbcClient jdbc, DeviceAuthService auth,
                         DeviceProvisioningService provisioning) {
        this.jdbc = jdbc;
        this.auth = auth;
        this.provisioning = provisioning;
    }

    @Transactional(noRollbackFor = org.springframework.web.server.ResponseStatusException.class)
    public void recordReading(ReadingRequest r, String token) {
        Device d = auth.authenticate(r.deviceCode(), token);
        Timestamp at = Timestamp.from(r.recordedAt() != null ? r.recordedAt() : Instant.now());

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
                .param("w", r.weightKg()).param("door", r.doorOpen()).param("at", at)
                .param("msg", r.messageId()).param("seq", r.sequence())
                .update();

        // Duplicate/replayed readings should not mutate hive weight or door state again.
        if (inserted == 0) {
            return;
        }

        // Reconcile the hive's managed weight with the accepted sensor reading. A fresh
        // reading replaces the harvest-adjusted value only when it is physically valid
        // and not older than the latest recorded weight.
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

        touchDevice(d);
        provisioning.activateOnFirstReading(d.id());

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
                VALUES
                    (CAST(:hive AS uuid), 'weight_anomaly',
                     'Sensor weight reading flagged as physically invalid.',
                     jsonb_build_object('weight_kg', CAST(:w AS numeric),
                                       'max_capacity_kg', CAST(:c AS numeric),
                                       'device_id', CAST(:dev AS uuid),
                                       'reason', CAST(:reason AS text)),
                     'device', CAST(:at AS timestamptz))
                """)
                .param("hive", hiveId).param("w", weight).param("c", maxCapacity)
                .param("dev", deviceId).param("reason", reason).param("at", occurredAt)
                .update();
    }

    /** Returns the configured maximum holding capacity for a hive, or null when unset. */
    public BigDecimal maxCapacityForHive(UUID hiveId) {
        return jdbc.sql("SELECT max_capacity_kg FROM public.hives WHERE id = CAST(:id AS uuid)")
                .param("id", hiveId)
                .query(BigDecimal.class)
                .optional()
                .orElse(null);
    }

    /**
     * Validates an incoming weight reading. Negative, non-finite or capacity-exceeding
     * values are never silently accepted.
     */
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

    /** True when a weight is physically acceptable for the configured capacity. */
    public static boolean isValidWeight(BigDecimal weight, BigDecimal maxCapacity) {
        try {
            validateWeight(weight, maxCapacity);
            return true;
        } catch (org.springframework.web.server.ResponseStatusException ex) {
            return false;
        }
    }

    @Transactional
    public void recordHealth(HealthRequest h, String token) {
        Device d = auth.authenticate(h.deviceCode(), token);
        Timestamp at = Timestamp.from(h.recordedAt() != null ? h.recordedAt() : Instant.now());

        jdbc.sql("""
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

        touchDevice(d);
    }

    private void touchDevice(Device d) {
        jdbc.sql("""
                UPDATE public.devices
                SET last_seen_at = NOW(),
                    status = CASE WHEN status IN ('inactive', 'offline') THEN 'active' ELSE status END
                WHERE id = :id
                  AND (status IN ('inactive', 'offline')
                       OR last_seen_at IS NULL
                       OR last_seen_at < NOW() - INTERVAL '30 seconds')
                """).param("id", d.id()).update();
    }

    /** Uses device_state to open/close a hive_openings row only when the door state changes. */
    private void detectDoorTransition(Device d, boolean doorOpen, Timestamp at) {
        Boolean previous = jdbc.sql("SELECT last_door_open FROM public.device_state WHERE device_id = :id FOR UPDATE")
                .param("id", d.id())
                .query(Boolean.class)
                .optional().orElse(null);

        jdbc.sql("""
                INSERT INTO public.device_state (device_id, last_door_open, updated_at)
                VALUES (:id, :open, NOW())
                ON CONFLICT (device_id) DO UPDATE
                SET last_door_open = EXCLUDED.last_door_open, updated_at = NOW()
                """).param("id", d.id()).param("open", doorOpen).update();

        boolean wasOpen = Boolean.TRUE.equals(previous);
        if (doorOpen && !wasOpen) {
            // unique partial index idx_one_opening_per_device guards against duplicates
            jdbc.sql("""
                    INSERT INTO public.hive_openings (hive_id, device_id, opening_type, opened_at)
                    VALUES (:hive, :dev, 'sensor_detected', :at)
                    ON CONFLICT DO NOTHING
                    """).param("hive", d.hiveId()).param("dev", d.id()).param("at", at).update();
        } else if (!doorOpen && wasOpen) {
            jdbc.sql("""
                    UPDATE public.hive_openings
                    SET closed_at = GREATEST(:at, opened_at)
                    WHERE device_id = :dev AND closed_at IS NULL
                    """).param("dev", d.id()).param("at", at).update();
        }
    }
}
