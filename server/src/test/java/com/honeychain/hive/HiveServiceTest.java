package com.honeychain.hive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.honeychain.hive.HiveDtos.Hive;
import com.honeychain.hive.HiveDtos.Opening;
import com.honeychain.hive.HiveDtos.Reading;
import com.honeychain.hive.HiveDtos.Summary;
import com.honeychain.hive.HiveDtos.Telemetry;
import com.honeychain.hive.HiveDtos.TelemetryPoint;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

/** Plain unit tests: the JdbcClient chain is faked, no real datasource is contacted. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class HiveServiceTest {

    private static final String OWNER_FILTER = "a.created_by = CAST(:uid AS uuid)";
    private static final Instant FIXED_TIME = Instant.parse("2026-11-28T10:00:00Z");

    private final UUID hiveId = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private final UUID apiaryId = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private final UUID deviceId = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private final UUID openingId = UUID.fromString("55555555-5555-4555-8555-555555555555");
    private final String uid = "11111111-1111-4111-8111-111111111111";

    @Mock
    private JdbcClient jdbc;

    private HiveService service;
    private final List<String> sqls = new ArrayList<>();
    private final Map<String, Object> params = new LinkedHashMap<>();
    private boolean aggregateEmpty;

    @BeforeEach
    void setUp() {
        service = new HiveService(jdbc);
        // Shared fake chain: only the service-level tests consume it; pure helper tests do not.
        lenient().when(jdbc.sql(anyString()))
                .thenAnswer(invocation -> fakeSpec(invocation.getArgument(0)));
    }

    @Test
    void dtoMappingUsesDatabaseColumnAliases() throws Exception {
        Hive hive = HiveService.HIVE_MAPPER.mapRow(resultSet(hiveRow()), 1);
        assertThat(hive.hiveCode()).isEqualTo("HIVE-001");
        assertThat(hive.apiaryName()).isEqualTo("Test Apiary");
        assertThat(hive.status()).isEqualTo("healthy");
        assertThat(hive.location()).isNull();
        assertThat(hive.installedAt()).isEqualTo(LocalDate.parse("2026-01-10"));
        assertThat(hive.deviceStatus()).isEqualTo("active");
        assertThat(hive.lastSeenAt()).isEqualTo(FIXED_TIME);
        assertThat(hive.latestReading()).isNull();
        assertThat(hive.isSample()).isTrue();

        Reading reading = HiveService.READING_MAPPER.mapRow(resultSet(sourceRow("aggregate")), 1);
        assertThat(reading.recordedAt()).isEqualTo(FIXED_TIME);
        assertThat(reading.temperature()).isEqualByComparingTo("34.2");
        assertThat(reading.humidity()).isEqualByComparingTo("61.5");
        assertThat(reading.weight()).isEqualByComparingTo("28.4");
        assertThat(reading.doorOpen()).isFalse();
        assertThat(reading.source()).isEqualTo("aggregate");

        TelemetryPoint point = HiveService.TELEMETRY_MAPPER.mapRow(resultSet(sourceRow("aggregate")), 1);
        assertThat(point.sampleCount()).isEqualByComparingTo("180");
        assertThat(point.source()).isEqualTo("aggregate");

        Opening opening = HiveService.OPENING_MAPPER.mapRow(resultSet(openingRow()), 1);
        assertThat(opening.reason()).isEqualTo("sensor_detected");
        assertThat(opening.closedAt()).isNull();
        assertThat(opening.durationMinutes()).isEqualByComparingTo("3.00");

        Summary summary = HiveService.SUMMARY_MAPPER.mapRow(resultSet(summaryRow()), 1);
        assertThat(summary.totalApiaries()).isEqualByComparingTo("1");
        assertThat(summary.staleHives()).isEqualByComparingTo("0");
    }

    @Test
    void durationMinutesConvertsSecondsWithTwoDecimalPlaces() {
        assertThat(HiveService.durationMinutes(new BigDecimal("180"))).isEqualByComparingTo("3.00");
        assertThat(HiveService.durationMinutes(new BigDecimal("90"))).isEqualByComparingTo("1.50");
        assertThat(HiveService.durationMinutes(null)).isNull();
    }

    @Test
    void telemetryResultMarksTruncationAndClampsListLength() {
        List<TelemetryPoint> rows = List.of(point("2026-11-28T09:00:00Z"),
                point("2026-11-28T09:10:00Z"), point("2026-11-28T09:20:00Z"));

        Telemetry truncated = HiveService.telemetryResult(hiveId, rows, 2);
        assertThat(truncated.hiveId()).isEqualTo(hiveId);
        assertThat(truncated.points()).hasSize(2);
        assertThat(truncated.truncated()).isTrue();

        Telemetry complete = HiveService.telemetryResult(hiveId, rows, 3);
        assertThat(complete.points()).hasSize(3);
        assertThat(complete.truncated()).isFalse();
    }

    @Test
    void limitIsClampedToHardMaximumAndRejectsNonPositiveValues() {
        assertThat(HiveService.clampLimit(1008)).isEqualTo(1008);
        assertThat(HiveService.clampLimit(99999)).isEqualTo(HiveService.MAX_TELEMETRY_LIMIT);
        assertThatThrownBy(() -> HiveService.clampLimit(0))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void summaryExcludesSeededSampleHivesFromProductionKpis() {
        assertThat(HiveService.SUMMARY_SQL)
                .contains("COALESCE(h.notes, '') NOT LIKE '%[SAMPLE-DATA]%'")
                .contains("COALESCE(a.description, '') NOT LIKE '%[SAMPLE-DATA]%'");
    }

    @Test
    void latestReadingPrefersAggregateAndFallsBackToRawOnlyWhenAbsent() {
        Reading aggregate = service.latestReading(hiveId, uid);
        assertThat(aggregate.source()).isEqualTo("aggregate");
        assertThat(aggregate.weight()).isEqualByComparingTo("28.4");

        aggregateEmpty = true;
        Reading raw = service.latestReading(hiveId, uid);
        assertThat(raw.source()).isEqualTo("raw");
    }

    @Test
    void staleAggregatesCannotMaskNewerRawReadings() {
        assertThat(HiveService.LATEST_AGGREGATE_SQL)
                .contains("s.window_start >= COALESCE(")
                .contains("SELECT max(r.recorded_at) FROM public.sensor_readings r WHERE r.hive_id = h.id");
        for (String sql : new String[]{HiveService.LIST_HIVES_SQL, HiveService.HIVE_BY_ID_SQL}) {
            assertThat(sql)
                    .contains("s.window_start >= COALESCE(")
                    .contains("SELECT max(r.recorded_at) FROM public.sensor_readings r WHERE r.hive_id = h.id");
        }
        assertThat(HiveService.TELEMETRY_RAW_AFTER_SQL)
                .contains("r.recorded_at > CAST(:after AS timestamptz)")
                .contains(OWNER_FILTER);
    }

    @Test
    void telemetryFallsBackToRawAndQueriesOneExtraRowForTruncation() {
        aggregateEmpty = true;
        Telemetry telemetry = service.telemetry(hiveId, uid,
                FIXED_TIME.minusSeconds(3600), FIXED_TIME, 99999);

        assertThat(telemetry.points()).hasSize(1);
        assertThat(telemetry.points().get(0).source()).isEqualTo("raw");
        assertThat(telemetry.truncated()).isFalse();
        assertThat(params.get("limit")).isEqualTo(HiveService.MAX_TELEMETRY_LIMIT + 1);
    }

    @Test
    void everySqlIncludesOwnershipFilter() {
        service.list(uid);
        service.get(hiveId, uid);
        service.summary(uid);
        service.telemetry(hiveId, uid, FIXED_TIME.minusSeconds(3600), FIXED_TIME, 100);
        service.openings(hiveId, uid, 50);
        service.latest(hiveId, uid);
        service.observations(hiveId, uid);
        aggregateEmpty = true;
        service.latestReading(hiveId, uid);

        assertThat(sqls).isNotEmpty()
                .allSatisfy(sql -> assertThat(sql).contains(OWNER_FILTER));
    }

    @Test
    void latestReadingAndHiveQueriesPreferManagedWeightOverStaleSensorReadings() {
        assertThat(HiveService.LATEST_AGGREGATE_SQL)
                .contains("h.weight_source IN ('manual_reconciliation', 'harvest_adjustment')")
                .contains("h.weight_updated_at >= s.window_start")
                .contains(OWNER_FILTER);
        assertThat(HiveService.LATEST_RAW_SQL)
                .contains("h.weight_source IN ('manual_reconciliation', 'harvest_adjustment')")
                .contains("h.weight_updated_at >= r.recorded_at")
                .contains(OWNER_FILTER);
        assertThat(HiveService.MANAGED_WEIGHT_SQL)
                .contains("h.weight_source IN ('manual_reconciliation', 'harvest_adjustment')")
                .contains(OWNER_FILTER);
        assertThat(HiveService.LIST_HIVES_SQL)
                .contains("THEN h.current_weight_kg")
                .contains("THEN h.weight_source")
                .contains(OWNER_FILTER);
        assertThat(HiveService.HIVE_BY_ID_SQL)
                .contains("THEN h.current_weight_kg")
                .contains("THEN h.weight_source")
                .contains(OWNER_FILTER);
    }

    @Test
    void listAndDetailQueriesUseTheSameDeviceConnectionStatusRules() {
        for (String sql : new String[]{HiveService.LIST_HIVES_SQL, HiveService.HIVE_BY_ID_SQL}) {
            assertThat(sql)
                    .contains("WHEN d.provisioning_status IN ('discovered', 'claimed', 'assigned') THEN 'provisioning'")
                    .contains("WHEN d.provisioning_status = 'provisioned' AND d.last_seen_at IS NULL THEN 'awaiting_first_communication'")
                    .contains("WHEN d.provisioning_status IN ('provisioned', 'active') THEN 'awaiting_first_communication'");
        }
    }

    @Test
    void recalibrationClearsStaleHarvestGoalThresholdsWithOwnershipFilter() {
        assertThat(HiveService.CLEAR_STALE_GOAL_EVENTS_SQL)
                .contains("DELETE FROM public.hive_harvest_goal_events")
                .contains("g.status = 'active'")
                .contains(OWNER_FILTER);
    }

    @Test
    void recalibrationRejectsWeightAboveConfiguredCapacity() {
        assertThatThrownBy(() -> service.recalibrateWeight(
                hiveId, new BigDecimal("60"), "sensor drift", uid))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY));
    }

    @Test
    void recalibrationUpdatesWeightAndWritesAdjustmentLedger() {
        HiveDtos.WeightState state = service.recalibrateWeight(
                hiveId, new BigDecimal("30"), "sensor drift", uid);

        assertThat(state.currentWeightKg()).isEqualByComparingTo("30");
        assertThat(state.weightSource()).isEqualTo("manual_reconciliation");
        assertThat(sqls).anySatisfy(sql -> {
            assertThat(sql).contains("INSERT INTO public.hive_weight_adjustments");
            assertThat(sql).contains("'recalibration'");
        });
        assertThat(sqls).anySatisfy(sql -> {
            assertThat(sql).contains("DELETE FROM public.hive_harvest_goal_events");
            assertThat(sql).contains(OWNER_FILTER);
        });
    }

    @Test
    void observationsAreScopedLimitedAndAlwaysAdvisory() {
        HiveDtos.Observations result = service.observations(hiveId, uid);

        assertThat(result.observations()).hasSize(1);
        HiveDtos.Observation observation = result.observations().get(0);
        assertThat(observation.advisory()).isTrue();
        assertThat(observation.isSample()).isTrue();
        assertThat(observation.observationType()).isEqualTo("bee_activity");
        assertThat(params.get("id")).isEqualTo(hiveId);
        assertThat(params.get("uid")).isEqualTo(uid);
        assertThat(sqls).anySatisfy(sql -> {
            assertThat(sql).contains("ai_observations");
            assertThat(sql).contains("LIMIT 20");
            assertThat(sql).contains(OWNER_FILTER);
        });
        assertThat(HiveService.OBSERVATIONS_SQL)
                .doesNotContain(" ? ")
                .contains("jsonb_exists(o.result_data, 'sample')");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private JdbcClient.StatementSpec fakeSpec(String sql) {
        sqls.add(sql);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        doAnswer(invocation -> {
            params.put(invocation.getArgument(0), invocation.getArgument(1));
            return spec;
        }).when(spec).param(anyString(), any());

        when(spec.query(any(RowMapper.class))).thenAnswer(invocation -> {
            RowMapper<Object> mapper = invocation.getArgument(0);
            JdbcClient.MappedQuerySpec<Object> mapped = mock(JdbcClient.MappedQuerySpec.class);
            when(mapped.list()).thenAnswer(ignored -> {
                List<Object> mappedRows = new ArrayList<>();
                for (Map<String, Object> row : rowsFor(sql)) {
                    mappedRows.add(mapper.mapRow(resultSet(row), 1));
                }
                return mappedRows;
            });
            return mapped;
        });
        when(spec.query(any(Class.class))).thenAnswer(invocation -> {
            JdbcClient.MappedQuerySpec<Object> mapped = mock(JdbcClient.MappedQuerySpec.class);
            when(mapped.optional()).thenAnswer(ignored ->
                    java.util.Optional.ofNullable(scalarFor(sql)));
            return mapped;
        });
        JdbcClient.ResultQuerySpec result = mock(JdbcClient.ResultQuerySpec.class);
        when(result.listOfRows()).thenAnswer(ignored -> rowsFor(sql));
        when(spec.query()).thenReturn(result);
        when(spec.update()).thenReturn(1);
        return spec;
    }

    private Object scalarFor(String sql) {
        if (sql.contains("SELECT max_capacity_kg")) {
            return new BigDecimal("50");
        }
        if (sql.contains("SELECT current_weight_kg")) {
            return new BigDecimal("28.4");
        }
        return null;
    }

    private List<Map<String, Object>> rowsFor(String sql) {
        if (sql.contains("total_apiaries")) {
            return List.of(summaryRow());
        }
        if (sql.contains("hive_openings")) {
            return List.of(openingRow());
        }
        if (sql.contains("ai_observations")) {
            return List.of(observationRow());
        }
        if (sql.contains("baseline_weight_kg")) {
            return List.of(weightStateRow());
        }
        if (sql.contains("apiary_name")) {
            return List.of(hiveRow());
        }
        if (sql.contains("sensor_10min_aggregates")) {
            if (aggregateEmpty) {
                return List.of();
            }
            Map<String, Object> row = sourceRow("aggregate");
            row.put("sample_count", new BigDecimal("180"));
            return List.of(row);
        }
        if (sql.contains("sensor_readings")) {
            return List.of(sourceRow("raw"));
        }
        return List.of();
    }

    private Map<String, Object> hiveRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", hiveId.toString());
        row.put("hive_code", "HIVE-001");
        row.put("name", "Hive 1");
        row.put("apiary_id", apiaryId.toString());
        row.put("apiary_name", "Test Apiary");
        row.put("status", "healthy");
        row.put("location", null);
        row.put("installed_at", LocalDate.parse("2026-01-10"));
        row.put("device_id", deviceId.toString());
        row.put("device_status", "active");
        row.put("last_seen_at", OffsetDateTime.parse("2026-11-28T10:00:00Z"));
        row.put("is_sample", Boolean.TRUE);
        row.put("recorded_at", null);
        row.put("temperature", null);
        row.put("humidity", null);
        row.put("weight", null);
        row.put("door_open", null);
        row.put("source", null);
        return row;
    }

    private Map<String, Object> sourceRow(String source) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("recorded_at", OffsetDateTime.parse("2026-11-28T10:00:00Z"));
        row.put("temperature", new BigDecimal("34.2"));
        row.put("humidity", new BigDecimal("61.5"));
        row.put("weight", new BigDecimal("28.4"));
        row.put("door_open", Boolean.FALSE);
        row.put("source", source);
        row.put("sample_count", new BigDecimal("180"));
        return row;
    }

    private Map<String, Object> openingRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", openingId.toString());
        row.put("hive_id", hiveId.toString());
        row.put("reason", "sensor_detected");
        row.put("opened_at", OffsetDateTime.parse("2026-11-28T09:00:00Z"));
        row.put("closed_at", null);
        row.put("duration_seconds", new BigDecimal("180"));
        return row;
    }

    private Map<String, Object> observationRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UUID.fromString("77777777-7777-4777-8777-777777777777").toString());
        row.put("hive_id", hiveId.toString());
        row.put("observation_type", "bee_activity");
        row.put("bee_count", 120);
        row.put("queen_detected", Boolean.TRUE);
        row.put("confidence", new BigDecimal("0.93"));
        row.put("model_version", "SAMPLE-DATA-v1");
        row.put("observed_at", OffsetDateTime.parse("2026-11-28T08:00:00Z"));
        row.put("is_sample", Boolean.TRUE);
        return row;
    }

    private Map<String, Object> weightStateRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", hiveId.toString());
        row.put("max_capacity_kg", new BigDecimal("50"));
        row.put("current_weight_kg", new BigDecimal("30"));
        row.put("baseline_weight_kg", new BigDecimal("25"));
        row.put("harvested_weight_kg", BigDecimal.ZERO);
        row.put("weight_updated_at", OffsetDateTime.parse("2026-12-24T10:00:00Z"));
        row.put("weight_source", "manual_reconciliation");
        return row;
    }

    private Map<String, Object> summaryRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("total_apiaries", BigDecimal.ONE);
        row.put("total_hives", BigDecimal.ONE);
        row.put("healthy_hives", BigDecimal.ONE);
        row.put("warning_hives", BigDecimal.ZERO);
        row.put("critical_hives", BigDecimal.ZERO);
        row.put("devices_total", BigDecimal.ONE);
        row.put("devices_active", BigDecimal.ONE);
        row.put("stale_hives", BigDecimal.ZERO);
        return row;
    }

    private TelemetryPoint point(String recordedAt) {
        return new TelemetryPoint(Instant.parse(recordedAt), BigDecimal.ONE, BigDecimal.ONE,
                BigDecimal.ONE, BigDecimal.ONE, "aggregate");
    }

    /** Minimal ResultSet: the mappers only call the getters implemented here. */
    private ResultSet resultSet(Map<String, Object> row) {
        return (ResultSet) Proxy.newProxyInstance(
                HiveServiceTest.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getObject".equals(name) || "getString".equals(name)
                            || "getBigDecimal".equals(name) || "getBoolean".equals(name)) {
                        return args != null && args.length > 0 ? row.get(args[0]) : null;
                    }
                    if ("next".equals(name)) {
                        return true;
                    }
                    if ("toString".equals(name)) {
                        return "fakeResultSet";
                    }
                    return null;
                });
    }
}
