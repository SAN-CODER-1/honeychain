package com.honeychain.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.honeychain.batch.BatchDtos.BatchDetail;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.Timestamp;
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
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class BatchServiceTest {

    private static final String UID = "11111111-1111-4111-8111-111111111111";
    private static final UUID BATCH_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");

    @Mock
    private JdbcClient jdbc;

    private BatchService service;
    private final List<String> sqls = new ArrayList<>();
    private final Map<String, Object> params = new LinkedHashMap<>();
    private boolean owned = true;

    @BeforeEach
    void setUp() {
        service = new BatchService(jdbc, new ObjectMapper());
        lenient().when(jdbc.sql(anyString())).thenAnswer(invocation -> fakeSpec(invocation.getArgument(0)));
    }

    @Test
    void listScopesToOwnerAndDerivesStatuses() {
        var list = service.list(UID);

        assertThat(list.batches()).hasSize(1);
        var batch = list.batches().get(0);
        assertThat(batch.isSample()).isTrue();
        assertThat(batch.blockchainStatus()).isEqualTo("not_anchored");
        assertThat(batch.qrStatus()).isEqualTo("not_generated");
        assertThat(batch.qualityStatus()).isEqualTo("SAMPLE-NORMAL");
        assertThat(sqls.get(0)).contains("b.created_by = CAST(:uid AS uuid)");
        assertThat(params.get("uid")).isEqualTo(UID);
    }

    @Test
    void getRejectsForeignBatchAndExposesVerifiedFalseWithoutAnchor() {
        owned = false;
        assertThatThrownBy(() -> service.get(BATCH_ID, UID))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        owned = true;
        BatchDetail detail = service.get(BATCH_ID, UID);
        assertThat(detail.blockchain().status()).isEqualTo("not_anchored");
        assertThat(detail.blockchain().verified()).isFalse();
        assertThat(detail.qrStatus()).isEqualTo("not_generated");
        assertThat(sqls).anySatisfy(sql -> assertThat(sql).contains("b.created_by = CAST(:uid AS uuid)"));
    }

    @Test
    void localDateNormalizesTimestamptzToUtc() {
        assertThat(BatchService.localDate(Timestamp.from(Instant.parse("2026-11-20T23:30:00Z"))))
                .isEqualTo(LocalDate.parse("2026-11-20"));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private JdbcClient.StatementSpec fakeSpec(String sql) {
        sqls.add(sql);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        doAnswer(invocation -> {
            params.put(invocation.getArgument(0), invocation.getArgument(1));
            return spec;
        }).when(spec).param(anyString(), any());

        lenient().when(spec.query(any(RowMapper.class))).thenAnswer(invocation -> {
            RowMapper<Object> mapper = invocation.getArgument(0);
            JdbcClient.MappedQuerySpec<Object> mapped = mock(JdbcClient.MappedQuerySpec.class);
            when(mapped.list()).thenAnswer(ignored -> {
                List<Object> rows = new ArrayList<>();
                for (Map<String, Object> row : rowsFor(sql)) {
                    rows.add(row.containsKey("__mapped") ? row.get("__mapped") : mapper.mapRow(resultSet(row), 1));
                }
                return rows;
            });
            return mapped;
        });
        lenient().when(spec.query()).thenAnswer(invocation -> {
            JdbcClient.ResultQuerySpec result = mock(JdbcClient.ResultQuerySpec.class);
            lenient().when(result.listOfRows()).thenAnswer(ignored -> rowsFor(sql));
            return result;
        });
        return spec;
    }

    private List<Map<String, Object>> rowsFor(String sql) {
        if (sql.contains("FROM public.honey_batches b") && sql.contains("WHERE b.created_by")) {
            return List.of(batchRow());
        }
        if (sql.contains("WHERE b.id = CAST(:id AS uuid)") && sql.contains("b.created_by = CAST(:uid AS uuid)")) {
            return owned ? List.of(batchRow()) : List.of();
        }
        if (sql.contains("FROM public.batch_harvests bh")) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("harvest_code", "H-001");
            row.put("hive_code", "HIVE-001");
            row.put("harvest_date", LocalDate.parse("2026-11-20"));
            row.put("quantity_kg", new BigDecimal("2.5"));
            return List.of(row);
        }
        if (sql.contains("FROM public.batch_events")) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("event_type", "harvest");
            row.put("description", "Harvested");
            row.put("source", "user");
            row.put("occurred_at", OffsetDateTime.parse("2026-11-20T10:00:00Z"));
            return List.of(row);
        }
        if (sql.contains("FROM public.batch_quality_screenings")) {
            return List.of(Map.of("result", "SAMPLE-NORMAL"));
        }
        if (sql.contains("FROM public.quality_tests")) {
            return List.of();
        }
        if (sql.contains("FROM public.blockchain_records br")) {
            return List.of();
        }
        return List.of();
    }

    private Map<String, Object> batchRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", BATCH_ID.toString());
        row.put("batch_code", "HNY-SAMPLE-001");
        row.put("public_id", UUID.fromString("55555555-5555-4555-8555-555555555555").toString());
        row.put("status", "active");
        row.put("total_quantity_kg", new BigDecimal("2.5"));
        row.put("created_at", OffsetDateTime.parse("2026-11-20T10:00:00Z"));
        row.put("updated_at", OffsetDateTime.parse("2026-11-20T10:00:00Z"));
        row.put("is_sample", Boolean.TRUE);
        row.put("source_hive_id", "44444444-4444-4444-8444-444444444444");
        row.put("source_hive_code", "HIVE-001");
        row.put("harvest_date", LocalDate.parse("2026-11-20"));
        row.put("quality_status", "SAMPLE-NORMAL");
        row.put("blockchain_status", "not_anchored");
        return row;
    }

    private ResultSet resultSet(Map<String, Object> row) {
        return (ResultSet) Proxy.newProxyInstance(
                BatchServiceTest.class.getClassLoader(),
                new Class<?>[] {ResultSet.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getObject".equals(name) || "getString".equals(name) || "getBigDecimal".equals(name) || "getBoolean".equals(name)) {
                        return args != null && args.length > 0 ? row.get(args[0]) : null;
                    }
                    if ("next".equals(name)) return true;
                    return null;
                });
    }
}
