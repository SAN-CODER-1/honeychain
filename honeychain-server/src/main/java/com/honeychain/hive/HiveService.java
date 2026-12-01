package com.honeychain.hive;

import com.honeychain.hive.HiveDtos;
import com.honeychain.ingest.IngestService;
import com.honeychain.hive.HiveDtos.Hive;
import com.honeychain.hive.HiveDtos.LatestCompat;
import com.honeychain.hive.HiveDtos.Observation;
import com.honeychain.hive.HiveDtos.Observations;
import com.honeychain.hive.HiveDtos.Opening;
import com.honeychain.hive.HiveDtos.Openings;
import com.honeychain.hive.HiveDtos.Reading;
import com.honeychain.hive.HiveDtos.Summary;
import com.honeychain.hive.HiveDtos.Telemetry;
import com.honeychain.hive.HiveDtos.TelemetryPoint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Ownership is enforced in SQL: hives always join their apiary and the caller's UUID comes
 * exclusively from the JWT subject, never from a request parameter.
 */
@Service
@Transactional(readOnly = true)
public class HiveService {

    public static final int DEFAULT_TELEMETRY_LIMIT = 1008;
    public static final int MAX_TELEMETRY_LIMIT = 4320;
    public static final int DEFAULT_OPENINGS_LIMIT = 50;
    private static final int LAST_24H_BUCKETS = 144;

    public static final String LIST_HIVES_SQL = """
            SELECT h.id, h.hive_code, h.name, h.apiary_id, a.name AS apiary_name, h.status,
                   a.location, h.installation_date AS installed_at,
                   d.id AS device_id, d.status AS device_status, d.last_seen_at,
                   COALESCE(h.notes, '') LIKE '%[SAMPLE-DATA]%'
                       OR COALESCE(a.description, '') LIKE '%[SAMPLE-DATA]%' AS is_sample,
                   COALESCE(agg.recorded_at, raw.recorded_at) AS recorded_at,
                   COALESCE(agg.temperature, raw.temperature) AS temperature,
                   COALESCE(agg.humidity, raw.humidity) AS humidity,
                   COALESCE(agg.weight, raw.weight) AS weight,
                   COALESCE(agg.door_open, raw.door_open) AS door_open,
                   CASE WHEN agg.recorded_at IS NOT NULL THEN 'aggregate' ELSE raw.source END AS source
            FROM public.hives h
            JOIN public.apiaries a ON a.id = h.apiary_id
            LEFT JOIN LATERAL (
                SELECT id, status, last_seen_at
                FROM public.devices
                WHERE hive_id = h.id
                ORDER BY last_seen_at DESC NULLS LAST, id
                LIMIT 1
            ) d ON TRUE
            LEFT JOIN LATERAL (
                SELECT s.window_start AS recorded_at, s.temperature_avg AS temperature,
                       s.humidity_avg AS humidity, s.weight_avg_kg AS weight,
                       s.last_door_open AS door_open
                FROM public.sensor_10min_aggregates s
                WHERE s.hive_id = h.id
                ORDER BY s.window_start DESC
                LIMIT 1
            ) agg ON TRUE
            LEFT JOIN LATERAL (
                SELECT r.recorded_at, r.temperature, r.humidity, r.weight_kg AS weight,
                       r.door_open, 'raw' AS source
                FROM public.sensor_readings r
                WHERE r.hive_id = h.id
                ORDER BY r.recorded_at DESC
                LIMIT 1
            ) raw ON TRUE
            WHERE a.created_by = CAST(:uid AS uuid)
            ORDER BY h.hive_code
            """;

    public static final String HIVE_BY_ID_SQL = """
            SELECT h.id, h.hive_code, h.name, h.apiary_id, a.name AS apiary_name, h.status,
                   a.location, h.installation_date AS installed_at,
                   d.id AS device_id, d.status AS device_status, d.last_seen_at,
                   COALESCE(h.notes, '') LIKE '%[SAMPLE-DATA]%'
                       OR COALESCE(a.description, '') LIKE '%[SAMPLE-DATA]%' AS is_sample,
                   COALESCE(agg.recorded_at, raw.recorded_at) AS recorded_at,
                   COALESCE(agg.temperature, raw.temperature) AS temperature,
                   COALESCE(agg.humidity, raw.humidity) AS humidity,
                   COALESCE(agg.weight, raw.weight) AS weight,
                   COALESCE(agg.door_open, raw.door_open) AS door_open,
                   CASE WHEN agg.recorded_at IS NOT NULL THEN 'aggregate' ELSE raw.source END AS source
            FROM public.hives h
            JOIN public.apiaries a ON a.id = h.apiary_id
            LEFT JOIN LATERAL (
                SELECT id, status, last_seen_at
                FROM public.devices
                WHERE hive_id = h.id
                ORDER BY last_seen_at DESC NULLS LAST, id
                LIMIT 1
            ) d ON TRUE
            LEFT JOIN LATERAL (
                SELECT s.window_start AS recorded_at, s.temperature_avg AS temperature,
                       s.humidity_avg AS humidity, s.weight_avg_kg AS weight,
                       s.last_door_open AS door_open
                FROM public.sensor_10min_aggregates s
                WHERE s.hive_id = h.id
                ORDER BY s.window_start DESC
                LIMIT 1
            ) agg ON TRUE
            LEFT JOIN LATERAL (
                SELECT r.recorded_at, r.temperature, r.humidity, r.weight_kg AS weight,
                       r.door_open, 'raw' AS source
                FROM public.sensor_readings r
                WHERE r.hive_id = h.id
                ORDER BY r.recorded_at DESC
                LIMIT 1
            ) raw ON TRUE
            WHERE h.id = CAST(:id AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
            """;

    public static final String LATEST_AGGREGATE_SQL = """
            SELECT s.window_start AS recorded_at, s.temperature_avg AS temperature,
                   s.humidity_avg AS humidity, s.weight_avg_kg AS weight,
                   s.last_door_open AS door_open, 'aggregate' AS source
            FROM public.sensor_10min_aggregates s
            JOIN public.hives h ON h.id = s.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE h.id = CAST(:id AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
            ORDER BY s.window_start DESC
            LIMIT 1
            """;

    public static final String LATEST_RAW_SQL = """
            SELECT r.recorded_at, r.temperature, r.humidity, r.weight_kg AS weight,
                   r.door_open, 'raw' AS source
            FROM public.sensor_readings r
            JOIN public.hives h ON h.id = r.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE h.id = CAST(:id AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
            ORDER BY r.recorded_at DESC
            LIMIT 1
            """;

    public static final String TELEMETRY_AGGREGATE_SQL = """
            SELECT s.window_start AS recorded_at, s.temperature_avg AS temperature,
                   s.humidity_avg AS humidity, s.weight_avg_kg AS weight,
                   s.sample_count, 'aggregate' AS source
            FROM public.sensor_10min_aggregates s
            JOIN public.hives h ON h.id = s.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE h.id = CAST(:id AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
              AND s.window_start BETWEEN CAST(:from AS timestamptz) AND CAST(:to AS timestamptz)
            ORDER BY s.window_start
            LIMIT :limit
            """;

    public static final String TELEMETRY_RAW_SQL = """
            SELECT r.recorded_at, r.temperature, r.humidity, r.weight_kg AS weight,
                   r.door_open, 1 AS sample_count, 'raw' AS source
            FROM public.sensor_readings r
            JOIN public.hives h ON h.id = r.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE h.id = CAST(:id AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
              AND r.recorded_at BETWEEN CAST(:from AS timestamptz) AND CAST(:to AS timestamptz)
            ORDER BY r.recorded_at
            LIMIT :limit
            """;

    public static final String OPENINGS_SQL = """
            SELECT o.id, o.hive_id,
                   COALESCE(NULLIF(o.opening_reason, ''), o.opening_type) AS reason,
                   o.opened_at, o.closed_at, o.duration_seconds
            FROM public.hive_openings o
            JOIN public.hives h ON h.id = o.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE h.id = CAST(:id AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
            ORDER BY o.opened_at DESC
            LIMIT :limit
            """;

    public static final String LAST_24H_AGGREGATES_SQL = """
            SELECT s.window_start AS recorded_at, s.temperature_avg AS temperature,
                   s.humidity_avg AS humidity, s.weight_avg_kg AS weight,
                   s.sample_count, 'aggregate' AS source
            FROM public.sensor_10min_aggregates s
            JOIN public.hives h ON h.id = s.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE h.id = CAST(:id AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
              AND s.window_start >= now() - interval '24 hours'
            ORDER BY s.window_start DESC
            LIMIT :limit
            """;

    public static final String OBSERVATIONS_SQL = """
            SELECT o.id, o.hive_id, o.observation_type, o.bee_count, o.queen_detected,
                   o.confidence, o.model_version, o.observed_at,
                   COALESCE(o.model_version, '') LIKE 'SAMPLE-DATA-%'
                       OR (o.result_data IS NOT NULL AND jsonb_exists(o.result_data, 'sample')) AS is_sample
            FROM public.ai_observations o
            JOIN public.hives h ON h.id = o.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE o.hive_id = CAST(:id AS uuid)
              AND a.created_by = CAST(:uid AS uuid)
            ORDER BY o.observed_at DESC, o.id DESC
            LIMIT 20
            """;

    public static final String SUMMARY_SQL = """
            SELECT CAST(count(DISTINCT a.id) AS numeric) AS total_apiaries,
                   CAST(count(DISTINCT h.id) AS numeric) AS total_hives,
                   CAST(count(DISTINCT h.id) FILTER (WHERE h.status = 'healthy') AS numeric) AS healthy_hives,
                   CAST(count(DISTINCT h.id) FILTER (WHERE h.status = 'warning') AS numeric) AS warning_hives,
                   CAST(count(DISTINCT h.id) FILTER (WHERE h.status = 'critical') AS numeric) AS critical_hives,
                   CAST(COALESCE(SUM(devices.total), 0) AS numeric) AS devices_total,
                   CAST(COALESCE(SUM(devices.active), 0) AS numeric) AS devices_active,
                   CAST(count(DISTINCT h.id) FILTER (
                       WHERE latest_device.last_seen_at IS NULL
                          OR latest_device.last_seen_at < now() - interval '15 minutes'
                   ) AS numeric) AS stale_hives
            FROM public.hives h
            JOIN public.apiaries a ON a.id = h.apiary_id
            LEFT JOIN LATERAL (
                SELECT count(*) AS total, count(*) FILTER (WHERE status = 'active') AS active
                FROM public.devices
                WHERE hive_id = h.id
            ) devices ON TRUE
            LEFT JOIN LATERAL (
                SELECT last_seen_at
                FROM public.devices
                WHERE hive_id = h.id
                ORDER BY last_seen_at DESC NULLS LAST, id
                LIMIT 1
            ) latest_device ON TRUE
            WHERE a.created_by = CAST(:uid AS uuid)
              AND COALESCE(h.notes, '') NOT LIKE '%[SAMPLE-DATA]%'
              AND COALESCE(a.description, '') NOT LIKE '%[SAMPLE-DATA]%'
            """;

    static final RowMapper<Hive> HIVE_MAPPER = (rs, rowNum) -> {
        Reading latest = null;
        if (rs.getObject("recorded_at") != null) {
            latest = new Reading(
                    instant(rs, "recorded_at"),
                    decimal(rs, "temperature"),
                    decimal(rs, "humidity"),
                    decimal(rs, "weight"),
                    rs.getObject("door_open", Boolean.class),
                    rs.getString("source")
            );
        }
        return new Hive(
                uuid(rs.getString("id")),
                rs.getString("hive_code"),
                rs.getString("name"),
                uuid(rs.getString("apiary_id")),
                rs.getString("apiary_name"),
                rs.getString("status"),
                rs.getString("location"),
                rs.getObject("installed_at", LocalDate.class),
                uuid(rs.getString("device_id")),
                rs.getString("device_status"),
                instant(rs, "last_seen_at"),
                latest,
                Boolean.TRUE.equals(rs.getObject("is_sample"))
        );
    };

    static final RowMapper<Reading> READING_MAPPER = (rs, rowNum) -> new Reading(
            instant(rs, "recorded_at"),
            decimal(rs, "temperature"),
            decimal(rs, "humidity"),
            decimal(rs, "weight"),
            rs.getObject("door_open", Boolean.class),
            rs.getString("source")
    );

    static final RowMapper<TelemetryPoint> TELEMETRY_MAPPER = (rs, rowNum) -> new TelemetryPoint(
            instant(rs, "recorded_at"),
            decimal(rs, "temperature"),
            decimal(rs, "humidity"),
            decimal(rs, "weight"),
            decimal(rs, "sample_count"),
            rs.getString("source")
    );

    static final RowMapper<Opening> OPENING_MAPPER = (rs, rowNum) -> new Opening(
            uuid(rs.getString("id")),
            uuid(rs.getString("hive_id")),
            rs.getString("reason"),
            instant(rs, "opened_at"),
            instant(rs, "closed_at"),
            durationMinutes(decimal(rs, "duration_seconds"))
    );

    static final RowMapper<Summary> SUMMARY_MAPPER = (rs, rowNum) -> new Summary(
            decimal(rs, "total_apiaries"),
            decimal(rs, "total_hives"),
            decimal(rs, "healthy_hives"),
            decimal(rs, "warning_hives"),
            decimal(rs, "critical_hives"),
            decimal(rs, "devices_total"),
            decimal(rs, "devices_active"),
            decimal(rs, "stale_hives")
    );

    static final RowMapper<Observation> OBSERVATION_MAPPER = (rs, rowNum) -> new Observation(
            uuid(rs.getString("id")),
            uuid(rs.getString("hive_id")),
            rs.getString("observation_type"),
            (Integer) rs.getObject("bee_count"),
            rs.getObject("queen_detected", Boolean.class),
            decimal(rs, "confidence"),
            rs.getString("model_version"),
            true,
            instant(rs, "observed_at"),
            rs.getBoolean("is_sample")
    );

    private final JdbcClient jdbc;

    public HiveService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Hive> list(String uid) {
        return jdbc.sql(LIST_HIVES_SQL)
                .param("uid", uid)
                .query(HIVE_MAPPER).list();
    }

    public Hive get(UUID id, String uid) {
        return findOwnedHive(id, uid);
    }

    public Summary summary(String uid) {
        return jdbc.sql(SUMMARY_SQL)
                .param("uid", uid)
                .query(SUMMARY_MAPPER).list().stream()
                .findFirst()
                .orElseGet(HiveService::emptySummary);
    }

    public Telemetry telemetry(UUID id, String uid, Instant from, Instant to, int limit) {
        requireOwned(id, uid);
        int effectiveLimit = clampLimit(limit);
        List<TelemetryPoint> aggregates = jdbc.sql(TELEMETRY_AGGREGATE_SQL)
                .param("id", id).param("uid", uid)
                .param("from", utc(from)).param("to", utc(to))
                .param("limit", effectiveLimit + 1)
                .query(TELEMETRY_MAPPER).list();
        if (!aggregates.isEmpty()) {
            return telemetryResult(id, aggregates, effectiveLimit);
        }
        // Only fall back when the range has no aggregate buckets at all.
        List<TelemetryPoint> raw = jdbc.sql(TELEMETRY_RAW_SQL)
                .param("id", id).param("uid", uid)
                .param("from", utc(from)).param("to", utc(to))
                .param("limit", effectiveLimit + 1)
                .query(TELEMETRY_MAPPER).list();
        return telemetryResult(id, raw, effectiveLimit);
    }

    public Openings openings(UUID id, String uid, int limit) {
        requireOwned(id, uid);
        return new Openings(jdbc.sql(OPENINGS_SQL)
                .param("id", id).param("uid", uid)
                .param("limit", clampLimit(limit))
                .query(OPENING_MAPPER).list());
    }

    /** Keeps the old response shape while using the ownership-checked service queries. */
    public LatestCompat latest(UUID id, String uid) {
        requireOwned(id, uid);
        List<TelemetryPoint> aggregates = jdbc.sql(LAST_24H_AGGREGATES_SQL)
                .param("id", id).param("uid", uid)
                .param("limit", LAST_24H_BUCKETS)
                .query(TELEMETRY_MAPPER).list();
        return new LatestCompat(latestReading(id, uid), aggregates);
    }

    public Observations observations(UUID id, String uid) {
        requireOwned(id, uid);
        return new Observations(jdbc.sql(OBSERVATIONS_SQL)
                .param("id", id).param("uid", uid)
                .query(OBSERVATION_MAPPER).list());
    }

    /** Aggregate windows are authoritative; raw readings are used only when no window exists. */
    public Reading latestReading(UUID hiveId, String uid) {
        return jdbc.sql(LATEST_AGGREGATE_SQL)
                .param("id", hiveId).param("uid", uid)
                .query(READING_MAPPER).list().stream()
                .findFirst()
                .orElseGet(() -> jdbc.sql(LATEST_RAW_SQL)
                        .param("id", hiveId).param("uid", uid)
                        .query(READING_MAPPER).list().stream()
                        .findFirst()
                        .orElse(null));
    }

    static int clampLimit(int limit) {
        if (limit < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be at least 1");
        }
        return Math.min(limit, MAX_TELEMETRY_LIMIT);
    }

    static Telemetry telemetryResult(UUID hiveId, List<TelemetryPoint> rows, int limit) {
        boolean truncated = rows.size() > limit;
        List<TelemetryPoint> points = truncated ? List.copyOf(rows.subList(0, limit)) : rows;
        return new Telemetry(hiveId, points, truncated);
    }

    static BigDecimal durationMinutes(BigDecimal seconds) {
        if (seconds == null) {
            return null;
        }
        return seconds.divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP);
    }

    @Transactional
    public HiveDtos.WeightState recalibrateWeight(UUID id, BigDecimal weight, String reason, String uid) {
        requireOwned(id, uid);
        BigDecimal maxCapacity = jdbc.sql("SELECT max_capacity_kg FROM public.hives WHERE id = CAST(:id AS uuid)")
                .param("id", id).query(BigDecimal.class).optional().orElse(null);
        IngestService.validateWeight(weight, maxCapacity);

        BigDecimal previous = jdbc.sql("SELECT current_weight_kg FROM public.hives WHERE id = CAST(:id AS uuid)")
                .param("id", id).query(BigDecimal.class).optional().orElse(null);

        jdbc.sql("""
                UPDATE public.hives
                SET current_weight_kg = CAST(:w AS numeric),
                    weight_updated_at = now(),
                    weight_source = 'manual_reconciliation',
                    updated_at = now()
                WHERE id = CAST(:id AS uuid)
                """)
                .param("w", weight).param("id", id).update();

        jdbc.sql("""
                INSERT INTO public.hive_weight_adjustments
                    (hive_id, adjustment_type, previous_weight_kg, new_weight_kg, delta_kg, reason, actor_id, metadata)
                VALUES
                    (CAST(:hive AS uuid), 'recalibration', CAST(:prev AS numeric), CAST(:new AS numeric),
                     CAST(:delta AS numeric), :reason, CAST(:uid AS uuid), jsonb_build_object('source', 'manual'))
                """)
                .param("hive", id).param("prev", previous).param("new", weight)
                .param("delta", weight.subtract(previous == null ? BigDecimal.ZERO : previous))
                .param("reason", reason == null ? "Manual recalibration" : reason)
                .param("uid", uid)
                .update();

        return weightState(id, uid);
    }

    public HiveDtos.WeightState weightState(UUID id, String uid) {
        requireOwned(id, uid);
        Map<String, Object> row = jdbc.sql("""
                SELECT h.id, h.max_capacity_kg, h.current_weight_kg, h.baseline_weight_kg,
                       h.harvested_weight_kg, h.weight_updated_at, h.weight_source
                FROM public.hives h
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE h.id = CAST(:id AS uuid)
                  AND a.created_by = CAST(:uid AS uuid)
                """)
                .param("id", id).param("uid", uid)
                .query().listOfRows().stream().findFirst()
                .orElseThrow(HiveService::notFound);
        return new HiveDtos.WeightState(
                UUID.fromString(row.get("id").toString()),
                objectDecimal(row.get("max_capacity_kg")),
                objectDecimal(row.get("current_weight_kg")),
                objectDecimal(row.get("baseline_weight_kg")),
                objectDecimal(row.get("harvested_weight_kg")),
                objectInstant(row.get("weight_updated_at")),
                row.get("weight_source") == null ? null : row.get("weight_source").toString()
        );
    }

    private Hive findOwnedHive(UUID id, String uid) {
        return jdbc.sql(HIVE_BY_ID_SQL)
                .param("id", id).param("uid", uid)
                .query(HIVE_MAPPER).list().stream()
                .findFirst()
                .orElseThrow(HiveService::notFound);
    }

    private void requireOwned(UUID id, String uid) {
        findOwnedHive(id, uid);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Hive not found");
    }

    private static BigDecimal objectDecimal(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal decimal) return decimal;
        if (value instanceof Number number) return BigDecimal.valueOf(number.doubleValue());
        return new BigDecimal(value.toString());
    }

    private static Instant objectInstant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant instant) return instant;
        if (value instanceof OffsetDateTime dateTime) return dateTime.toInstant();
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toInstant();
        return Instant.parse(value.toString());
    }

    private static Summary emptySummary() {
        return new Summary(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    private static UUID uuid(String value) {
        return value == null ? null : UUID.fromString(value);
    }

    private static BigDecimal decimal(ResultSet rs, String column) throws SQLException {
        return rs.getBigDecimal(column);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /** PostgreSQL JDBC binds OffsetDateTime directly; Instant is converted before binding. */
    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
