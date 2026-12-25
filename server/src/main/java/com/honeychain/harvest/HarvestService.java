package com.honeychain.harvest;

import com.fasterxml.jackson.core.type.TypeReference;
import com.honeychain.cache.CacheService;
import com.honeychain.harvest.HarvestDtos.*;
import com.honeychain.ingest.IngestService;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Thin wrapper over the SQL workflow functions (Module 23). Those functions use auth.uid(),
 * so every call first sets the Supabase JWT claims for the current transaction.
 */
@Service
public class HarvestService {

    private final JdbcClient jdbc;
    private final CacheService cache;

    public HarvestService(JdbcClient jdbc) {
        this(jdbc, CacheService.disabled());
    }

    @Autowired
    public HarvestService(JdbcClient jdbc, CacheService cache) {
        this.jdbc = jdbc;
        this.cache = cache;
    }

    private void actAs(String userId) {
        String claims = "{\"sub\":\"" + userId + "\",\"role\":\"authenticated\"}";
        jdbc.sql("SELECT set_config('request.jwt.claims', :c, true), set_config('request.jwt.claim.sub', :s, true)")
                .param("c", claims).param("s", userId)
                .query().listOfRows();
    }

    @Transactional
    public UUID start(StartRequest r, String userId) {
        actAs(userId);
        requireOwnedHiveDevice(r.hiveId(), r.deviceId(), userId);
        BigDecimal weight = r.initialWeightKg();
        if (weight == null) {
            weight = jdbc.sql("""
                    SELECT weight_kg FROM public.sensor_readings
                    WHERE device_id = :d AND weight_kg IS NOT NULL
                    ORDER BY recorded_at DESC LIMIT 1
                    """).param("d", r.deviceId()).query(BigDecimal.class).optional()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "No weight reading found for this device; send initial_weight_kg"));
        }

        BigDecimal maxCapacity = jdbc.sql("SELECT max_capacity_kg FROM public.hives WHERE id = CAST(:h AS uuid)")
                .param("h", r.hiveId()).query(BigDecimal.class).optional().orElse(null);
        IngestService.validateWeight(weight, maxCapacity);
        UUID sessionId = jdbc.sql("SELECT public.start_harvest_session(:h, :d, CAST(:w AS numeric))")
                .param("h", r.hiveId()).param("d", r.deviceId()).param("w", weight)
                .query(UUID.class).single();
        cache.bump(userId);
        return sessionId;
    }

    @Transactional
    public BigDecimal submitFinalWeight(UUID sessionId, BigDecimal finalWeight, String userId) {
        actAs(userId);
        requireOwnedSession(sessionId, userId);
        BigDecimal result = jdbc.sql("SELECT public.submit_harvest_final_weight(:s, CAST(:w AS numeric))")
                .param("s", sessionId).param("w", finalWeight)
                .query(BigDecimal.class).single();
        cache.bump(userId);
        return result;
    }

    @Transactional
    public Map<String, Object> confirm(UUID sessionId, ConfirmRequest r, String userId) {
        actAs(userId);
        requireOwnedSession(sessionId, userId);

        // Validate the confirmed quantity against the available harvestable weight.
        Map<String, Object> session = jdbc.sql("""
                SELECT initial_weight_kg, final_weight_kg, estimated_harvest_kg
                FROM public.harvest_sessions
                WHERE id = CAST(:s AS uuid)
                """)
                .param("s", sessionId)
                .query().listOfRows().stream().findFirst().orElse(null);
        if (session != null) {
            BigDecimal confirmed = r.confirmedQuantityKg();
            BigDecimal available = decimal(session.get("estimated_harvest_kg"));
            if (available == null) {
                BigDecimal initial = decimal(session.get("initial_weight_kg"));
                BigDecimal finalW = decimal(session.get("final_weight_kg"));
                if (initial != null && finalW != null) {
                    available = initial.subtract(finalW);
                }
            }
            if (available != null && confirmed != null
                    && confirmed.compareTo(available.add(new BigDecimal("0.001"))) > 0) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Confirmed harvest quantity exceeds the available harvestable weight of "
                                + available.setScale(3, java.math.RoundingMode.HALF_UP) + " kg");
            }
        }
        Map<String, Object> result = jdbc.sql("""
                SELECT created_harvest_id AS harvest_id, created_batch_id AS batch_id
                FROM public.confirm_harvest_session(:s, CAST(:q AS numeric), CAST(:r AS text))
                """)
                .param("s", sessionId).param("q", r.confirmedQuantityKg()).param("r", r.correctionReason())
                .query().singleRow();

        // A goal-linked session completes its production cycle only after the
        // farmer-confirmed harvest/batch has been created successfully.
        jdbc.sql(HarvestGoalService.COMPLETE_GOAL_FOR_SESSION_SQL)
                .param("s", sessionId).update();

        // Update the hive's managed weight after a confirmed harvest. This is done
        // only after confirmation and in the same transaction as batch creation.
        // The adjustment is recorded as a separate auditable event; historical
        // sensor readings are never modified.
        applyHarvestWeightAdjustment(sessionId, r.confirmedQuantityKg(), userId);
        cache.bump(userId);
        cache.bump("public");
        return result;
    }

    @Transactional
    public void reject(UUID sessionId, String reason, String userId) {
        actAs(userId);
        requireOwnedSession(sessionId, userId);
        jdbc.sql("SELECT public.reject_harvest_session(:s, CAST(:r AS text))")
                .param("s", sessionId).param("r", reason).query().listOfRows();
        cache.bump(userId);
    }

    @Transactional
    public void cancel(UUID sessionId, String reason, String userId) {
        actAs(userId);
        requireOwnedSession(sessionId, userId);
        jdbc.sql("SELECT public.cancel_harvest_session(:s, CAST(:r AS text))")
                .param("s", sessionId).param("r", reason).query().listOfRows();
        cache.bump(userId);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> get(UUID sessionId, String userId) {
        return cache.getOrLoad(userId, "harvest-sessions:" + sessionId, Duration.ofSeconds(5),
                new TypeReference<Map<String, Object>>() {}, () -> {
                    Map<String, Object> session = jdbc.sql("""
                            SELECT s.*
                            FROM public.harvest_sessions s
                            JOIN public.hives h ON h.id = s.hive_id
                            JOIN public.apiaries a ON a.id = h.apiary_id
                            WHERE s.id = :s
                              AND a.created_by = CAST(:uid AS uuid)
                            """)
                            .param("s", sessionId).param("uid", userId)
                            .query().listOfRows().stream().findFirst()
                            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Harvest session not found"));
                    List<Map<String, Object>> events = jdbc.sql("""
                            SELECT e.*
                            FROM public.harvest_session_events e
                            JOIN public.harvest_sessions s ON s.id = e.session_id
                            JOIN public.hives h ON h.id = s.hive_id
                            JOIN public.apiaries a ON a.id = h.apiary_id
                            WHERE e.session_id = :s
                              AND a.created_by = CAST(:uid AS uuid)
                            ORDER BY e.occurred_at, e.created_at
                            """)
                            .param("s", sessionId).param("uid", userId)
                            .query().listOfRows();
                    return Map.of("session", session, "events", events);
                });
    }

    private void applyHarvestWeightAdjustment(UUID sessionId, BigDecimal confirmedQuantity, String userId) {
        java.util.Optional<Map<String, Object>> sessionOpt = jdbc.sql("""
                SELECT s.hive_id, s.initial_weight_kg, s.confirmed_harvest_kg
                FROM public.harvest_sessions s
                WHERE s.id = CAST(:s AS uuid)
                """)
                .param("s", sessionId)
                .query().listOfRows().stream().findFirst();
        if (sessionOpt.isEmpty()) {
            return;
        }
        Map<String, Object> session = sessionOpt.get();

        UUID hiveId = uuid(session.get("hive_id"));
        BigDecimal previousWeight = decimal(session.get("initial_weight_kg"));
        // Prefer the hive's managed current weight when it has been reconciled.
        BigDecimal managed = jdbc.sql("SELECT current_weight_kg FROM public.hives WHERE id = CAST(:h AS uuid)")
                .param("h", hiveId)
                .query(BigDecimal.class).optional().orElse(null);
        if (managed != null) {
            previousWeight = managed;
        }
        if (previousWeight == null) {
            previousWeight = BigDecimal.ZERO;
        }
        BigDecimal harvested = confirmedQuantity == null ? BigDecimal.ZERO : confirmedQuantity;
        BigDecimal newWeight = previousWeight.subtract(harvested);
        if (newWeight.compareTo(BigDecimal.ZERO) < 0) {
            newWeight = BigDecimal.ZERO;
        }
        newWeight = newWeight.setScale(3, java.math.RoundingMode.HALF_UP);

        jdbc.sql("""
                UPDATE public.hives
                SET current_weight_kg = CAST(:w AS numeric),
                    baseline_weight_kg = CAST(:w AS numeric),
                    harvested_weight_kg = COALESCE(harvested_weight_kg, 0) + CAST(:h AS numeric),
                    weight_updated_at = now(),
                    weight_source = 'harvest_adjustment',
                    updated_at = now()
                WHERE id = CAST(:id AS uuid)
                """)
                .param("w", newWeight).param("h", harvested).param("id", hiveId)
                .update();

        jdbc.sql("""
                INSERT INTO public.hive_weight_adjustments
                    (hive_id, adjustment_type, previous_weight_kg, new_weight_kg, delta_kg,
                     reason, actor_id, harvest_session_id, metadata)
                VALUES
                    (CAST(:hive AS uuid), 'harvest', CAST(:prev AS numeric), CAST(:new AS numeric),
                     CAST(:delta AS numeric), 'Confirmed harvest', CAST(:actor AS uuid),
                     CAST(:session AS uuid), jsonb_build_object('confirmed_quantity_kg', CAST(:qty AS numeric)))
                """)
                .param("hive", hiveId).param("prev", previousWeight).param("new", newWeight)
                .param("delta", newWeight.subtract(previousWeight)).param("actor", userId)
                .param("session", sessionId).param("qty", harvested)
                .update();
    }

    private static UUID uuid(Object value) {
        if (value == null) return null;
        if (value instanceof UUID id) return id;
        return UUID.fromString(value.toString());
    }

    private static BigDecimal decimal(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal decimal) return decimal;
        if (value instanceof Number number) return BigDecimal.valueOf(number.doubleValue());
        return new BigDecimal(value.toString());
    }

    private void requireOwnedSession(UUID sessionId, String userId) {
        jdbc.sql("""
                SELECT s.id
                FROM public.harvest_sessions s
                JOIN public.hives h ON h.id = s.hive_id
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE s.id = :s
                  AND a.created_by = CAST(:uid AS uuid)
                """)
                .param("s", sessionId).param("uid", userId)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Harvest session not found"));
    }

    private void requireOwnedHiveDevice(UUID hiveId, UUID deviceId, String userId) {
        jdbc.sql("""
                SELECT d.id
                FROM public.devices d
                JOIN public.hives h ON h.id = d.hive_id
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE d.id = :d
                  AND h.id = :h
                  AND a.created_by = CAST(:uid AS uuid)
                """)
                .param("d", deviceId).param("h", hiveId).param("uid", userId)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Hive or device not found"));
    }
}
