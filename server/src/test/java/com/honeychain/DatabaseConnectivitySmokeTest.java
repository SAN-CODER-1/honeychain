package com.honeychain;

import static org.assertj.core.api.Assertions.assertThat;

import com.honeychain.hive.HiveService;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Phase 2 read-only connectivity proof.
 * Uses the application's real datasource configuration (DB_URL/DB_USER/DB_PASSWORD).
 * No schema object is created, altered, or dropped.
 */
@SpringBootTest
@Tag("integration")
class DatabaseConnectivitySmokeTest {

    @Autowired
    private JdbcClient jdbc;

    @Test
    void configuredDatasourceCanRunReadOnlyQuery() {
        Integer result = jdbc.sql("SELECT 1").query(Integer.class).single();
        assertThat(result).isEqualTo(1);
    }

    @Test
    void configuredUserCanReadTablesTheServerUses() {
        // Hardcoded whitelist only — no untrusted input is concatenated into SQL.
        String[] tables = {
                "devices", "sensor_readings", "hive_openings", "harvest_sessions",
                "honey_batches", "batch_events", "blockchain_records"
        };
        for (String table : tables) {
            Long count = jdbc.sql("SELECT count(*) FROM public." + table)
                    .query(Long.class).single();
            assertThat(count).as("read access to public.%s", table).isGreaterThanOrEqualTo(0L);
        }
    }

    /**
     * Module 1: execute the new read-only queries with an arbitrary owner UUID. No owned rows
     * should be returned; no positive ownership data is asserted and nothing is mutated.
     */
    @Test
    void moduleOneQueriesReturnNoRowsForArbitraryOwnerUuid() {
        UUID arbitraryUid = UUID.randomUUID();
        UUID arbitraryHiveId = UUID.randomUUID();
        Instant from = Instant.parse("2026-01-01T00:00:00Z");
        Instant to = Instant.parse("2026-12-31T00:00:00Z");
        Map<String, Object> params = Map.of(
                "uid", arbitraryUid, "id", arbitraryHiveId,
                "from", OffsetDateTime.ofInstant(from, ZoneOffset.UTC),
                "to", OffsetDateTime.ofInstant(to, ZoneOffset.UTC), "limit", 5);

        assertThat(jdbc.sql(HiveService.LIST_HIVES_SQL).params(params).query().listOfRows()).isEmpty();
        assertThat(jdbc.sql(HiveService.HIVE_BY_ID_SQL).params(params).query().listOfRows()).isEmpty();
        assertThat(jdbc.sql(HiveService.LATEST_AGGREGATE_SQL).params(params).query().listOfRows()).isEmpty();
        assertThat(jdbc.sql(HiveService.LATEST_RAW_SQL).params(params).query().listOfRows()).isEmpty();
        assertThat(jdbc.sql(HiveService.TELEMETRY_AGGREGATE_SQL).params(params).query().listOfRows()).isEmpty();
        assertThat(jdbc.sql(HiveService.TELEMETRY_RAW_SQL).params(params).query().listOfRows()).isEmpty();
        assertThat(jdbc.sql(HiveService.LAST_24H_AGGREGATES_SQL).params(params).query().listOfRows()).isEmpty();
        assertThat(jdbc.sql(HiveService.OPENINGS_SQL).params(params).query().listOfRows()).isEmpty();

        // Aggregate-free queries still return one all-zero row.
        Map<String, Object> summary = jdbc.sql(HiveService.SUMMARY_SQL)
                .param("uid", arbitraryUid).query().listOfRows().stream()
                .findFirst().orElseThrow();
        for (String key : new String[]{
                "total_apiaries", "total_hives", "healthy_hives", "warning_hives",
                "critical_hives", "devices_total", "devices_active", "stale_hives"}) {
            assertThat(((Number) summary.get(key)).longValue())
                    .as("summary key %s", key).isZero();
        }
    }
}
