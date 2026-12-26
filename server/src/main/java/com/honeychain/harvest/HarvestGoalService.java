package com.honeychain.harvest;

import com.fasterxml.jackson.core.type.TypeReference;
import com.honeychain.cache.CacheService;
import com.honeychain.harvest.HarvestDtos.StartRequest;
import com.honeychain.harvest.HarvestGoalDtos.BaselineResetRequest;
import com.honeychain.harvest.HarvestGoalDtos.GoalDto;
import com.honeychain.harvest.HarvestGoalDtos.GoalEventDto;
import com.honeychain.harvest.HarvestGoalDtos.GoalUpsertRequest;
import com.honeychain.harvest.HarvestGoalDtos.ProgressResponse;
import com.honeychain.harvest.HarvestGoalDtos.StartHarvestResponse;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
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
 * Goal-driven harvest preparation.
 *
 * <p>Estimated accumulation is derived from smoothed hive weight, never from a
 * browser-supplied value. It is advisory only: the existing harvest-session
 * workflow still requires the farmer's final weight and confirmed quantity.
 */
@Service
@Transactional
public class HarvestGoalService {

    static final String OWNER_FILTER = "a.created_by = CAST(:uid AS uuid)";

    static final String OWNED_HIVE_SQL = """
            SELECT h.id
            FROM public.hives h
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE h.id = CAST(:id AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
            """;

    static final String ACTIVE_GOAL_SQL = """
            SELECT g.*
            FROM public.hive_harvest_goals g
            JOIN public.hives h ON h.id = g.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE g.hive_id = CAST(:id AS uuid)
              AND g.status = 'active'
              AND a.created_by = CAST(:uid AS uuid)
            ORDER BY g.created_at DESC
            LIMIT 1
            """;

    static final String AGGREGATE_WEIGHT_SQL = """
            SELECT ROUND(AVG(w.weight_kg), 3) AS smoothed_weight_kg,
                   MAX(w.recorded_at) AS recorded_at,
                   COUNT(*)::integer AS sample_count,
                   'aggregate' AS source
            FROM (
                SELECT s.weight_avg_kg AS weight_kg, s.window_start AS recorded_at
                FROM public.sensor_10min_aggregates s
                JOIN public.hives h ON h.id = s.hive_id
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE s.hive_id = CAST(:id AS uuid)
                  AND s.weight_avg_kg IS NOT NULL
                  AND a.created_by = CAST(:uid AS uuid)
                  AND s.window_start >= COALESCE(
                      (SELECT max(r.recorded_at) FROM public.sensor_readings r WHERE r.hive_id = h.id),
                      s.window_start)
                  AND s.window_start >= (
                      SELECT max(s2.window_start) - interval '30 minutes'
                      FROM public.sensor_10min_aggregates s2
                      WHERE s2.hive_id = CAST(:id AS uuid)
                        AND s2.weight_avg_kg IS NOT NULL)
                ORDER BY s.window_start DESC
                LIMIT 3
            ) w
            """;

    static final String RAW_WEIGHT_SQL = """
            SELECT ROUND(AVG(w.weight_kg), 3) AS smoothed_weight_kg,
                   MAX(w.recorded_at) AS recorded_at,
                   COUNT(*)::integer AS sample_count,
                   'raw' AS source
            FROM (
                SELECT r.weight_kg, r.recorded_at
                FROM public.sensor_readings r
                JOIN public.hives h ON h.id = r.hive_id
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE r.hive_id = CAST(:id AS uuid)
                  AND r.weight_kg IS NOT NULL
                  AND a.created_by = CAST(:uid AS uuid)
                ORDER BY r.recorded_at DESC
                LIMIT 30
            ) w
            """;

    static final String MANAGED_WEIGHT_SQL = """
            SELECT h.current_weight_kg, h.weight_updated_at, h.weight_source
            FROM public.hives h
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE h.id = CAST(:id AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
            """;

    static final String ACTIVE_SESSION_SQL = """
            SELECT s.id
            FROM public.harvest_sessions s
            JOIN public.hives h ON h.id = s.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE s.hive_id = CAST(:id AS uuid)
              AND s.status IN ('started', 'weight_detected', 'awaiting_confirmation')
              AND a.created_by = CAST(:uid AS uuid)
            ORDER BY s.started_at DESC
            LIMIT 1
            """;

    static final String DEVICE_SQL = """
            SELECT d.id
            FROM public.devices d
            JOIN public.hives h ON h.id = d.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE h.id = CAST(:id AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
            ORDER BY d.last_seen_at DESC NULLS LAST, d.id
            LIMIT 1
            """;

    static final String NOTIFICATIONS_SQL = """
            SELECT e.threshold_percent, e.progress_percent, e.estimated_increase_kg,
                   e.smoothed_weight_kg, e.notified_at
            FROM public.hive_harvest_goal_events e
            JOIN public.hive_harvest_goals g ON g.id = e.goal_id
            JOIN public.hives h ON h.id = g.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE e.goal_id = CAST(:g AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
            ORDER BY e.threshold_percent
            """;

    public static final String COMPLETE_GOAL_FOR_SESSION_SQL = """
            UPDATE public.hive_harvest_goals
            SET status = 'completed',
                completed_at = now(),
                updated_at = now()
            WHERE id IN (SELECT goal_id FROM public.harvest_sessions WHERE id = CAST(:s AS uuid))
              AND status = 'active'
              AND id IS NOT NULL
            """;

    static final String THRESHOLD_EVENT_SQL = """
            INSERT INTO public.hive_harvest_goal_events
                (goal_id, hive_id, threshold_percent, progress_percent,
                 estimated_increase_kg, smoothed_weight_kg, actor_id)
            VALUES
                (CAST(:g AS uuid), CAST(:h AS uuid), :t, CAST(:p AS numeric),
                 CAST(:e AS numeric), CAST(:w AS numeric), CAST(:uid AS uuid))
            ON CONFLICT (goal_id, threshold_percent) DO NOTHING
            """;

    static final BigDecimal THRESHOLD_PREPARE = new BigDecimal("95");
    static final BigDecimal THRESHOLD_REACHED = new BigDecimal("100");

    private final JdbcClient jdbc;
    private final HarvestService harvestService;
    private final CacheService cache;

    public HarvestGoalService(JdbcClient jdbc, HarvestService harvestService) {
        this(jdbc, harvestService, CacheService.disabled());
    }

    @Autowired
    public HarvestGoalService(JdbcClient jdbc, HarvestService harvestService, CacheService cache) {
        this.jdbc = jdbc;
        this.harvestService = harvestService;
        this.cache = cache;
    }

    /** Recomputes progress and records 95%/100% notifications idempotently. */
    public ProgressResponse progress(UUID hiveId, String uid) {
        return cache.getOrLoad(uid, "harvest-goals:" + hiveId, Duration.ofSeconds(5),
                new TypeReference<ProgressResponse>() {}, () -> loadProgress(hiveId, uid));
    }

    private ProgressResponse loadProgress(UUID hiveId, String uid) {
        requireOwnedHive(hiveId, uid);
        Map<String, Object> goalRow = activeGoal(hiveId, uid);
        if (goalRow == null) {
            return new ProgressResponse(null, List.of());
        }

        UUID goalId = uuid(goalRow.get("id"));
        BigDecimal target = decimal(goalRow.get("target_kg"));
        BigDecimal baseline = decimal(goalRow.get("baseline_kg"));
        WeightSnapshot snapshot = smoothedWeight(hiveId, uid);
        BigDecimal weight = snapshot.weight();
        BigDecimal increase = weight == null ? null : weight.subtract(baseline).max(BigDecimal.ZERO).setScale(3, RoundingMode.HALF_UP);
        BigDecimal progressPercent = progressPercent(increase, target);
        UUID activeSession = activeSession(hiveId, uid);

        if (weight != null && progressPercent != null) {
            if (progressPercent.compareTo(THRESHOLD_PREPARE) >= 0) {
                recordThreshold(goalId, hiveId, 95, progressPercent, increase, weight, uid);
            }
            if (progressPercent.compareTo(THRESHOLD_REACHED) >= 0) {
                recordThreshold(goalId, hiveId, 100, progressPercent, increase, weight, uid);
            }
        }

        boolean reached = isReached(progressPercent);
        boolean recommended = reached || isPreparationRecommended(progressPercent);
        String state = stateFor(weight != null, activeSession, progressPercent);
        String message = messageFor(state, reached);

        GoalDto goal = new GoalDto(
                goalId,
                hiveId,
                target,
                baseline,
                instant(goalRow.get("baseline_recorded_at")),
                string(goalRow.get("status")),
                weight,
                snapshot.recordedAt(),
                snapshot.source(),
                snapshot.sampleCount(),
                increase,
                progressPercent,
                state,
                message,
                recommended,
                reached,
                activeSession,
                instant(goalRow.get("created_at")),
                instant(goalRow.get("updated_at"))
        );
        return new ProgressResponse(goal, notifications(goalId, uid));
    }

    /** Creates the first goal or replaces the active goal; old goals stay as history. */
    public ProgressResponse upsert(UUID hiveId, GoalUpsertRequest request, String uid) {
        requireOwnedHive(hiveId, uid);
        BigDecimal baseline = request.baselineKg();
        Instant baselineRecordedAt = Instant.now();
        if (baseline == null) {
            WeightSnapshot snapshot = smoothedWeight(hiveId, uid);
            if (snapshot.weight() == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Provide baseline_kg or wait for a weight reading from the hive device");
            }
            baseline = snapshot.weight();
            baselineRecordedAt = snapshot.recordedAt();
        }

        BigDecimal maxCapacity = jdbc.sql("SELECT max_capacity_kg FROM public.hives WHERE id = CAST(:id AS uuid)")
                .param("id", hiveId)
                .query(BigDecimal.class).optional().orElse(null);
        if (maxCapacity != null && baseline.add(request.targetKg()).compareTo(maxCapacity) > 0) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Harvest goal baseline + target exceeds the configured hive capacity of " + maxCapacity + " kg");
        }

        Map<String, Object> existing = activeGoal(hiveId, uid);
        UUID goalId;
        if (existing == null) {
            goalId = jdbc.sql("""
                    INSERT INTO public.hive_harvest_goals
                        (hive_id, target_kg, baseline_kg, baseline_recorded_at, status, created_by, updated_at)
                    VALUES
                        (CAST(:h AS uuid), CAST(:t AS numeric), CAST(:b AS numeric), CAST(:at AS timestamptz),
                         'active', CAST(:uid AS uuid), now())
                    RETURNING id
                    """)
                    .param("h", hiveId).param("t", request.targetKg()).param("b", baseline)
                    .param("at", OffsetDateTime.ofInstant(baselineRecordedAt, java.time.ZoneOffset.UTC))
                    .param("uid", uid)
                    .query(UUID.class).single();
        } else {
            goalId = uuid(existing.get("id"));
            jdbc.sql("""
                    UPDATE public.hive_harvest_goals
                    SET target_kg = CAST(:t AS numeric),
                        baseline_kg = CAST(:b AS numeric),
                        baseline_recorded_at = CAST(:at AS timestamptz),
                        updated_at = now()
                    WHERE id = CAST(:g AS uuid)
                    """)
                    .param("t", request.targetKg()).param("b", baseline)
                    .param("at", OffsetDateTime.ofInstant(baselineRecordedAt, java.time.ZoneOffset.UTC))
                    .param("g", goalId)
                    .update();
        }
        clearNotifications(goalId, hiveId, uid);
        cache.bump(uid);
        return progress(hiveId, uid);
    }

    /** Restarts an active goal from a new post-harvest weight, or opens a new cycle. */
    public ProgressResponse resetBaseline(UUID hiveId, BaselineResetRequest request, String uid) {
        requireOwnedHive(hiveId, uid);
        BigDecimal baseline = request.baselineKg();
        Instant baselineRecordedAt = Instant.now();
        if (baseline == null) {
            WeightSnapshot snapshot = smoothedWeight(hiveId, uid);
            if (snapshot.weight() == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Provide baseline_kg or wait for a weight reading from the hive device");
            }
            baseline = snapshot.weight();
            baselineRecordedAt = snapshot.recordedAt();
        }
        OffsetDateTime at = OffsetDateTime.ofInstant(baselineRecordedAt, java.time.ZoneOffset.UTC);

        Map<String, Object> active = activeGoal(hiveId, uid);
        UUID goalId;
        if (active != null) {
            goalId = uuid(active.get("id"));
            jdbc.sql("""
                    UPDATE public.hive_harvest_goals
                    SET baseline_kg = CAST(:b AS numeric),
                        baseline_recorded_at = CAST(:at AS timestamptz),
                        status = 'active',
                        completed_at = NULL,
                        updated_at = now()
                    WHERE id = CAST(:g AS uuid)
                    """)
                    .param("b", baseline).param("at", at).param("g", goalId)
                    .update();
        } else {
            Map<String, Object> previous = jdbc.sql("""
                    SELECT target_kg
                    FROM public.hive_harvest_goals
                    WHERE hive_id = CAST(:h AS uuid)
                    ORDER BY created_at DESC
                    LIMIT 1
                    """)
                    .param("h", hiveId)
                    .query().listOfRows().stream().findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "Set a harvest goal before resetting the baseline"));
            goalId = jdbc.sql("""
                    INSERT INTO public.hive_harvest_goals
                        (hive_id, target_kg, baseline_kg, baseline_recorded_at, status, created_by, updated_at)
                    VALUES
                        (CAST(:h AS uuid), CAST(:t AS numeric), CAST(:b AS numeric), CAST(:at AS timestamptz),
                         'active', CAST(:uid AS uuid), now())
                    RETURNING id
                    """)
                    .param("h", hiveId).param("t", previous.get("target_kg")).param("b", baseline)
                    .param("at", at).param("uid", uid)
                    .query(UUID.class).single();
        }
        clearNotifications(goalId, hiveId, uid);
        cache.bump(uid);
        return progress(hiveId, uid);
    }

    /**
     * Starts the existing harvest-session workflow from a goal-driven estimate.
     * The server resolves the device mapping and uses the smoothed weight; no
     * browser-supplied weight is accepted here.
     */
    public StartHarvestResponse startHarvest(UUID hiveId, String uid) {
        ProgressResponse current = progress(hiveId, uid);
        GoalDto goal = current.goal();
        if (goal == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Set a harvest goal before starting a harvest session");
        }
        if (!"active".equals(goal.status())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "This harvest goal is no longer active. Reset the baseline first.");
        }
        if (goal.activeSessionId() != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "An open harvest session already exists for this hive");
        }
        if (goal.smoothedWeightKg() == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "No weight reading is available for this hive yet");
        }
        if (!isPreparationRecommended(goal.progressPercent())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "The goal has not reached the 95% harvest-preparation threshold yet");
        }

        UUID deviceId = jdbc.sql(DEVICE_SQL)
                .param("id", hiveId).param("uid", uid)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "No registered device is available for this hive"));

        UUID sessionId = harvestService.start(
                new StartRequest(hiveId, deviceId, goal.smoothedWeightKg()), uid);
        jdbc.sql("""
                UPDATE public.harvest_sessions
                SET goal_id = CAST(:g AS uuid),
                    baseline_kg = CAST(:b AS numeric),
                    smoothed_weight_kg = CAST(:w AS numeric),
                    estimated_increase_kg = CAST(:e AS numeric),
                    target_kg = CAST(:t AS numeric),
                    updated_at = now()
                WHERE id = CAST(:s AS uuid)
                """)
                .param("g", goal.id()).param("b", goal.baselineKg())
                .param("w", goal.smoothedWeightKg()).param("e", goal.estimatedIncreaseKg())
                .param("t", goal.targetKg()).param("s", sessionId)
                .update();
        cache.bump(uid);

        return new StartHarvestResponse(
                sessionId, hiveId, goal.id(), goal.targetKg(), goal.baselineKg(),
                goal.smoothedWeightKg(), goal.estimatedIncreaseKg(), goal.progressPercent());
    }

    static BigDecimal progressPercent(BigDecimal increase, BigDecimal target) {
        if (increase == null || target == null || target.signum() <= 0) {
            return null;
        }
        return increase.multiply(BigDecimal.valueOf(100)).divide(target, 1, RoundingMode.HALF_UP);
    }

    static boolean isPreparationRecommended(BigDecimal progressPercent) {
        return progressPercent != null && progressPercent.compareTo(THRESHOLD_PREPARE) >= 0;
    }

    static boolean isReached(BigDecimal progressPercent) {
        return progressPercent != null && progressPercent.compareTo(THRESHOLD_REACHED) >= 0;
    }

    static String stateFor(boolean hasReading, UUID activeSession, BigDecimal progressPercent) {
        if (!hasReading) return "waiting_for_weight";
        if (activeSession != null) return "harvest_in_progress";
        if (isReached(progressPercent)) return "goal_reached";
        if (isPreparationRecommended(progressPercent)) return "harvest_preparation_recommended";
        return "monitoring";
    }

    static String messageFor(String state, boolean reached) {
        return switch (state) {
            case "waiting_for_weight" -> "Waiting for a weight reading from the hive device.";
            case "harvest_in_progress" -> "Harvest session is open. Finish or cancel it before starting another.";
            case "goal_reached" -> "Goal reached — inspect the hive and start harvesting.";
            case "harvest_preparation_recommended" -> "Harvest preparation recommended — inspect the hive before harvesting.";
            case "completed" -> "Harvest goal completed. Reset the baseline to start a new production cycle.";
            case "cancelled" -> "This goal was cancelled. Set a new goal to continue monitoring.";
            default -> reached ? "Goal reached." : "Monitoring estimated honey accumulation.";
        };
    }

    private Map<String, Object> activeGoal(UUID hiveId, String uid) {
        return jdbc.sql(ACTIVE_GOAL_SQL)
                .param("id", hiveId).param("uid", uid)
                .query().listOfRows().stream().findFirst().orElse(null);
    }

    private WeightSnapshot smoothedWeight(UUID hiveId, String uid) {
        Map<String, Object> row = jdbc.sql(AGGREGATE_WEIGHT_SQL)
                .param("id", hiveId).param("uid", uid)
                .query().listOfRows().stream().findFirst().orElse(null);
        if (row == null || decimal(row.get("smoothed_weight_kg")) == null) {
            row = jdbc.sql(RAW_WEIGHT_SQL)
                    .param("id", hiveId).param("uid", uid)
                    .query().listOfRows().stream().findFirst().orElse(null);
        }
        WeightSnapshot sensor = row == null
                ? new WeightSnapshot(null, null, 0, null)
                : new WeightSnapshot(
                        decimal(row.get("smoothed_weight_kg")),
                        instant(row.get("recorded_at")),
                        intValue(row.get("sample_count")),
                        string(row.get("source")));
        return managedWeightOverride(hiveId, uid, sensor);
    }

    /**
     * A manual recalibration or confirmed harvest adjustment is authoritative until a newer
     * accepted sensor reading arrives (ingest switches weight_source back to 'sensor').
     */
    private WeightSnapshot managedWeightOverride(UUID hiveId, String uid, WeightSnapshot sensor) {
        Map<String, Object> managed = jdbc.sql(MANAGED_WEIGHT_SQL)
                .param("id", hiveId).param("uid", uid)
                .query().listOfRows().stream().findFirst().orElse(null);
        if (managed == null) {
            return sensor;
        }
        BigDecimal current = decimal(managed.get("current_weight_kg"));
        Instant updatedAt = instant(managed.get("weight_updated_at"));
        String source = string(managed.get("weight_source"));
        if (current == null || updatedAt == null
                || (!"manual_reconciliation".equals(source) && !"harvest_adjustment".equals(source))) {
            return sensor;
        }
        if (sensor.weight() != null && sensor.recordedAt() != null
                && updatedAt.isBefore(sensor.recordedAt())) {
            return sensor;
        }
        return new WeightSnapshot(current, updatedAt, 1, source);
    }

    private UUID activeSession(UUID hiveId, String uid) {
        return jdbc.sql(ACTIVE_SESSION_SQL)
                .param("id", hiveId).param("uid", uid)
                .query(UUID.class).optional().orElse(null);
    }

    private void recordThreshold(UUID goalId, UUID hiveId, int threshold, BigDecimal progress,
                                 BigDecimal increase, BigDecimal weight, String uid) {
        jdbc.sql(THRESHOLD_EVENT_SQL)
                .param("g", goalId).param("h", hiveId).param("t", threshold)
                .param("p", progress).param("e", increase).param("w", weight).param("uid", uid)
                .update();
    }

    private List<GoalEventDto> notifications(UUID goalId, String uid) {
        return jdbc.sql(NOTIFICATIONS_SQL)
                .param("g", goalId).param("uid", uid)
                .query().listOfRows().stream()
                .map(row -> new GoalEventDto(
                        intValue(row.get("threshold_percent")),
                        decimal(row.get("progress_percent")),
                        decimal(row.get("estimated_increase_kg")),
                        decimal(row.get("smoothed_weight_kg")),
                        instant(row.get("notified_at"))))
                .toList();
    }

    private void clearNotifications(UUID goalId, UUID hiveId, String uid) {
        requireOwnedHive(hiveId, uid);
        jdbc.sql("DELETE FROM public.hive_harvest_goal_events WHERE goal_id = CAST(:g AS uuid)")
                .param("g", goalId).update();
    }

    private void requireOwnedHive(UUID hiveId, String uid) {
        jdbc.sql(OWNED_HIVE_SQL)
                .param("id", hiveId).param("uid", uid)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Hive not found"));
    }

    private static BigDecimal decimal(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal decimal) return decimal;
        if (value instanceof Number number) return BigDecimal.valueOf(number.doubleValue());
        return new BigDecimal(value.toString());
    }

    private static int intValue(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static String string(Object value) {
        return value == null ? null : value.toString();
    }

    private static UUID uuid(Object value) {
        return value instanceof UUID id ? id : value == null ? null : UUID.fromString(value.toString());
    }

    private static Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant instant) return instant;
        if (value instanceof OffsetDateTime dateTime) return dateTime.toInstant();
        if (value instanceof Timestamp timestamp) return timestamp.toInstant();
        return Instant.parse(value.toString());
    }

    private record WeightSnapshot(BigDecimal weight, Instant recordedAt, int sampleCount, String source) {}
}
