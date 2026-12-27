package com.honeychain.batch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class BlockchainServiceTest {

    private static final String OWNER_FILTER = "a.created_by = CAST(:uid AS uuid)";

    private final UUID batchId = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private final UUID recordId = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private final UUID hiveId = UUID.fromString("55555555-5555-4555-8555-555555555555");
    private final String uid = "11111111-1111-4111-8111-111111111111";

    @Mock
    private JdbcClient jdbc;

    private BlockchainService service;
    private final List<String> sqls = new ArrayList<>();
    private final Map<String, Object> params = new LinkedHashMap<>();
    private boolean ownedBatch = true;
    private String batchCode = "HNY-001";
    private List<Map<String, Object>> latestRows = List.of();

    @BeforeEach
    void setUp() {
        service = new BlockchainService(jdbc, new ObjectMapper());
        lenient().when(jdbc.sql(anyString())).thenAnswer(invocation -> fakeSpec(invocation.getArgument(0)));
    }

    @Test
    void createRecordRejectsForeignOrMissingBatch() {
        ownedBatch = false;

        assertThatThrownBy(() -> service.createRecord(batchId, uid))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> {
                    ResponseStatusException ex = (ResponseStatusException) error;
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(ex.getReason()).isEqualTo("Batch not found");
                });

        assertThat(sqls).hasSize(1);
        assertThat(sqls.get(0)).contains("FROM public.honey_batches b").contains("b.created_by = CAST(:uid AS uuid)").contains(OWNER_FILTER);
        assertThat(params.get("uid")).isEqualTo(uid);
    }

    @Test
    void createRecordRejectsSampleBatches() {
        batchCode = "HNY-SAMPLE-001";

        assertThatThrownBy(() -> service.createRecord(batchId, uid))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> {
                    ResponseStatusException ex = (ResponseStatusException) error;
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getReason()).contains("Sample batches");
                });

        assertThat(sqls).hasSize(1);
    }

    @Test
    void createRecordCreatesHashAndOutboxForOwnedBatch() {
        ownedBatch = true;

        Map<String, Object> result = service.createRecord(batchId, uid);

        assertThat(result.get("blockchain_record_id")).isEqualTo(recordId);
        assertThat(result.get("snapshot_version")).isEqualTo(1);
        assertThat(result.get("status")).isEqualTo("queued");
        assertThat(result.get("data_hash")).asString().matches("^[0-9a-f]{64}$");
        assertThat(sqls.get(0)).contains(OWNER_FILTER).contains("FOR UPDATE OF b");
        assertThat(sqls).anySatisfy(sql -> assertThat(sql).contains("INSERT INTO public.blockchain_records"));
        assertThat(sqls).anySatisfy(sql -> assertThat(sql).contains("INSERT INTO public.blockchain_outbox"));
        verify(jdbc, never()).sql("SELECT * FROM public.honey_batches WHERE id = :b FOR UPDATE");
    }

    @Test
    void createRecordIsIdempotentWhileUnchangedAndInFlight() {
        Map<String, Object> first = service.createRecord(batchId, uid);
        String hash = (String) first.get("data_hash");

        sqls.clear();
        Map<String, Object> latest = new LinkedHashMap<>();
        latest.put("id", recordId);
        latest.put("data_hash", hash);
        latest.put("snapshot_version", 1);
        latest.put("outbox_status", "submitted");
        latest.put("anchor_status", null);
        latestRows = List.of(latest);

        Map<String, Object> second = service.createRecord(batchId, uid);

        assertThat(second.get("blockchain_record_id")).isEqualTo(recordId);
        assertThat(second.get("snapshot_version")).isEqualTo(1);
        assertThat(second.get("status")).isEqualTo("existing");
        assertThat(sqls).noneSatisfy(sql -> assertThat(sql).contains("INSERT INTO public.blockchain_records"));
        assertThat(sqls).noneSatisfy(sql -> assertThat(sql).contains("INSERT INTO public.blockchain_outbox"));
    }

    @Test
    void createRecordRequeuesFailedOutboxForSameSnapshot() {
        Map<String, Object> first = service.createRecord(batchId, uid);
        String hash = (String) first.get("data_hash");

        sqls.clear();
        Map<String, Object> latest = new LinkedHashMap<>();
        latest.put("id", recordId);
        latest.put("data_hash", hash);
        latest.put("snapshot_version", 1);
        latest.put("outbox_status", "failed");
        latest.put("anchor_status", "failed");
        latestRows = List.of(latest);

        Map<String, Object> second = service.createRecord(batchId, uid);

        assertThat(second.get("status")).isEqualTo("queued");
        assertThat(second.get("blockchain_record_id")).isEqualTo(recordId);
        assertThat(sqls).anySatisfy(sql -> assertThat(sql).contains("UPDATE public.blockchain_outbox"));
        assertThat(sqls).noneSatisfy(sql -> assertThat(sql).contains("INSERT INTO public.blockchain_records"));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private JdbcClient.StatementSpec fakeSpec(String sql) {
        sqls.add(sql);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        doAnswer(invocation -> {
            params.put(invocation.getArgument(0), invocation.getArgument(1));
            return spec;
        }).when(spec).param(anyString(), any());

        lenient().when(spec.query()).thenAnswer(invocation -> {
            JdbcClient.ResultQuerySpec result = mock(JdbcClient.ResultQuerySpec.class);
            lenient().when(result.listOfRows()).thenAnswer(ignored -> rowsFor(sql));
            lenient().when(result.singleRow()).thenAnswer(ignored -> singleFor(sql));
            return result;
        });
        lenient().when(spec.query(any(Class.class))).thenAnswer(invocation -> {
            Class<?> type = invocation.getArgument(0);
            JdbcClient.MappedQuerySpec<Object> mapped = mock(JdbcClient.MappedQuerySpec.class);
            lenient().when(mapped.single()).thenAnswer(ignored -> typedSingleFor(sql, type));
            return mapped;
        });
        lenient().when(spec.update()).thenReturn(1);
        return spec;
    }

    private List<Map<String, Object>> rowsFor(String sql) {
        if (sql.contains("FOR UPDATE OF b")) {
            if (!ownedBatch) return List.of();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("batch_code", batchCode);
            return List.of(row);
        }
        if (sql.contains("FROM public.honey_batches") && sql.contains("WHERE id = CAST(:b AS uuid)")) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("batch_code", batchCode);
            row.put("public_id", "PUB-001");
            row.put("total_quantity_kg", new BigDecimal("10.5"));
            row.put("status", "created");
            return List.of(row);
        }
        if (sql.contains("FROM public.blockchain_records br")) {
            return latestRows;
        }
        if (sql.contains("FROM public.batch_harvests")) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("harvest_code", "H-1");
            row.put("harvest_date", LocalDate.parse("2026-11-20"));
            row.put("hive_id", hiveId);
            row.put("quantity_used_kg", new BigDecimal("2.5"));
            return List.of(row);
        }
        if (sql.contains("FROM public.batch_quality_screenings")) return List.of();
        if (sql.contains("FROM public.quality_tests")) return List.of();
        if (sql.contains("FROM public.processing_records")) return List.of();
        if (sql.contains("FROM public.packaging_lots")) return List.of();
        return List.of();
    }

    private Map<String, Object> singleFor(String sql) {
        if (sql.contains("INSERT INTO public.blockchain_records")) {
            return Map.of("id", recordId);
        }
        throw new AssertionError("Unexpected singleRow query: " + sql);
    }

    private Object typedSingleFor(String sql, Class<?> type) {
        if (sql.contains("COALESCE(MAX(snapshot_version), 0) + 1") && Integer.class.equals(type)) {
            return 1;
        }
        if (sql.contains("RETURNING id") && UUID.class.equals(type)) {
            return recordId;
        }
        throw new AssertionError("Unexpected typed query: " + sql + " for " + type);
    }
}
