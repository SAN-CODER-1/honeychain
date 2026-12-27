package com.honeychain.publicapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.honeychain.batch.BatchSnapshotService;
import com.honeychain.cache.CacheService;
import com.honeychain.publicapi.PublicDtos.PublicBatch;
import com.honeychain.publicapi.PublicDtos.PublicBlockchain;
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
class PublicVerificationServiceTest {

    private static final UUID BATCH_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");

    @Mock
    private JdbcClient jdbc;

    private static final String HASH = "a".repeat(64);

    private PublicVerificationService service;
    private boolean found = true;
    private Map<String, Object> blockchainRow;

    @BeforeEach
    void setUp() {
        service = new PublicVerificationService(jdbc, new ObjectMapper());
        lenient().when(jdbc.sql(anyString())).thenAnswer(invocation -> fakeSpec(invocation.getArgument(0)));
    }

    @Test
    void verifyReturnsOnlyPublicAllowlistedFields() {
        PublicBatch batch = service.verify("HNY-SAMPLE-001");

        assertThat(batch.batchCode()).isEqualTo("HNY-SAMPLE-001");
        assertThat(batch.isSample()).isTrue();
        assertThat(batch.blockchainStatus()).isEqualTo("not_anchored");
        assertThat(batch.origin().apiaryName()).isEqualTo("Apiary A");
        assertThat(batch.events()).hasSize(1);
        assertThat(batch.events().get(0).eventType()).isEqualTo("harvest");
        // Public DTO has no actor/created_by/device fields by construction.
    }

    @Test
    void verifyReturnsNotFoundForMissingBatch() {
        found = false;
        assertThatThrownBy(() -> service.verify("missing"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void localDateNormalizesTimestamptzToUtc() {
        assertThat(PublicVerificationService.localDate(
                Timestamp.from(Instant.parse("2026-11-20T23:30:00Z"))))
                .isEqualTo(LocalDate.parse("2026-11-20"));
    }

    @Test
    void recomputeHashUsesCompactKeySortedJson() {
        String snapshot = """
                {"sample": true, "status": "packaged", "public_id": "a313fcec-bf9a-466d-8070-bcde73b37f5a", "batch_code": "HNY-SAMPLE-001", "quantity_kg": 12.400, "harvest_code": "HARVEST-SAMPLE-001", "harvest_date": "2026-11-10T14:11:39.421175+00:00"}
                """;
        assertThat(service.recomputeHash(snapshot))
                .isEqualTo("0e7f7bd85fd3a4865473987ac6fb83f064da7bda39a99cfbec09b6f1a8069778");
    }

    @Test
    void confirmedProofIsKeptWhenLiveChainCheckMatches() {
        blockchainRow = confirmedBlockchainRow();
        PublicBlockchain proof = verifyWithLiveCheck(new OnChainVerificationService.Result(
                OnChainVerificationService.Outcome.CONFIRMED, null));

        assertThat(proof.status()).isEqualTo("confirmed");
        assertThat(proof.verified()).isTrue();
    }

    @Test
    void confirmedProofIsRejectedWhenLiveChainCheckMismatches() {
        blockchainRow = confirmedBlockchainRow();
        PublicBlockchain proof = verifyWithLiveCheck(new OnChainVerificationService.Result(
                OnChainVerificationService.Outcome.MISMATCH, "different hash on-chain"));

        assertThat(proof.status()).isEqualTo("verification_failed");
        assertThat(proof.verified()).isFalse();
        assertThat(proof.reason()).contains("on-chain registry");
    }

    @Test
    void confirmedProofIsNotVerifiedWhenLiveChainCheckIsUnavailable() {
        blockchainRow = confirmedBlockchainRow();
        PublicBlockchain proof = verifyWithLiveCheck(new OnChainVerificationService.Result(
                OnChainVerificationService.Outcome.UNAVAILABLE, "timeout"));

        assertThat(proof.status()).isEqualTo("verification_unavailable");
        assertThat(proof.verified()).isFalse();
        assertThat(proof.reason()).contains("temporarily unavailable");
    }

    private PublicBlockchain verifyWithLiveCheck(OnChainVerificationService.Result result) {
        BatchSnapshotService snapshots = mock(BatchSnapshotService.class);
        lenient().when(snapshots.hashStored(any())).thenReturn(HASH);
        lenient().when(snapshots.build(BATCH_ID))
                .thenReturn(new BatchSnapshotService.Snapshot("{}", HASH, Map.of()));
        OnChainVerificationService onChain = mock(OnChainVerificationService.class);
        when(onChain.enabled()).thenReturn(true);
        when(onChain.verify(eq("HNY-SAMPLE-001"), eq(HASH), anyLong(), eq("0xcontract")))
                .thenReturn(result);
        PublicVerificationService liveService = new PublicVerificationService(
                jdbc, new ObjectMapper(), CacheService.disabled(), snapshots, onChain);
        return liveService.verify("HNY-SAMPLE-001").blockchain();
    }

    private Map<String, Object> confirmedBlockchainRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("data_hash", HASH);
        row.put("hash_algorithm", "SHA-256");
        row.put("snapshot_version", 2);
        row.put("snapshot_json", "{}");
        row.put("anchor_status", "confirmed");
        row.put("network", "Polygon Amoy Testnet");
        row.put("contract_address", "0xcontract");
        row.put("transaction_hash", "0xtx");
        row.put("block_number", 123L);
        row.put("confirmation_count", 5);
        row.put("verified_at", OffsetDateTime.parse("2026-12-27T10:00:00Z"));
        row.put("error_message", null);
        row.put("outbox_status", "completed");
        row.put("outbox_last_error", null);
        return row;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private JdbcClient.StatementSpec fakeSpec(String sql) {
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        doAnswer(invocation -> spec).when(spec).param(anyString(), any());

        lenient().when(spec.query()).thenAnswer(invocation -> {
            JdbcClient.ResultQuerySpec result = mock(JdbcClient.ResultQuerySpec.class);
            lenient().when(result.listOfRows()).thenAnswer(ignored -> rowsFor(sql));
            return result;
        });
        lenient().when(spec.query(any(RowMapper.class))).thenAnswer(invocation -> {
            RowMapper<Object> mapper = invocation.getArgument(0);
            JdbcClient.MappedQuerySpec<Object> mapped = mock(JdbcClient.MappedQuerySpec.class);
            when(mapped.list()).thenAnswer(ignored -> {
                List<Object> rows = new ArrayList<>();
                for (Map<String, Object> row : rowsFor(sql)) {
                    rows.add(mapper.mapRow(resultSet(row), 1));
                }
                return rows;
            });
            return mapped;
        });
        return spec;
    }

    private List<Map<String, Object>> rowsFor(String sql) {
        if (sql.contains("FROM public.honey_batches b")) {
            if (!found) return List.of();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", BATCH_ID);
            row.put("batch_code", "HNY-SAMPLE-001");
            row.put("public_id", UUID.fromString("55555555-5555-4555-8555-555555555555"));
            row.put("status", "active");
            row.put("total_quantity_kg", new BigDecimal("2.5"));
            row.put("is_sample", Boolean.TRUE);
            return List.of(row);
        }
        if (sql.contains("FROM public.batch_harvests bh")) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("apiary_name", "Apiary A");
            row.put("hive_code", "HIVE-001");
            row.put("location", "Colombo");
            row.put("harvest_date", LocalDate.parse("2026-11-20"));
            return List.of(row);
        }
        if (sql.contains("FROM public.batch_events")) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("event_type", "harvest");
            row.put("description", "Harvested");
            row.put("occurred_at", OffsetDateTime.parse("2026-11-20T10:00:00Z"));
            return List.of(row);
        }
        if (sql.contains("FROM public.blockchain_records br")) {
            return blockchainRow == null ? List.of() : List.of(blockchainRow);
        }
        return List.of();
    }

    private ResultSet resultSet(Map<String, Object> row) {
        return (ResultSet) Proxy.newProxyInstance(
                PublicVerificationServiceTest.class.getClassLoader(),
                new Class<?>[] {ResultSet.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getObject".equals(name) || "getString".equals(name)) {
                        return args != null && args.length > 0 ? row.get(args[0]) : null;
                    }
                    if ("getLong".equals(name)) {
                        Object value = args != null && args.length > 0 ? row.get(args[0]) : null;
                        return value instanceof Number number ? number.longValue() : 0L;
                    }
                    if ("getInt".equals(name)) {
                        Object value = args != null && args.length > 0 ? row.get(args[0]) : null;
                        return value instanceof Number number ? number.intValue() : 0;
                    }
                    return null;
                });
    }
}
