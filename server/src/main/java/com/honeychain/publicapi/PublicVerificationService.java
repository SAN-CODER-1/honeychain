package com.honeychain.publicapi;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.honeychain.batch.BatchSnapshotService;
import com.honeychain.batch.BlockchainProofEvaluator;
import com.honeychain.cache.CacheService;
import com.honeychain.publicapi.PublicDtos.PublicBatch;
import com.honeychain.publicapi.PublicDtos.PublicBlockchain;
import com.honeychain.publicapi.PublicDtos.PublicEvent;
import com.honeychain.publicapi.PublicDtos.PublicOrigin;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class PublicVerificationService {

    static final String BATCH_SQL = """
            SELECT b.id, b.batch_code, b.public_id, b.status, b.total_quantity_kg,
                   b.batch_code LIKE 'HNY-SAMPLE-%' AS is_sample
            FROM public.honey_batches b
            WHERE b.batch_code = :code
            """;

    static final String ORIGIN_SQL = """
            SELECT a.name AS apiary_name, hv.hive_code, a.location, h.harvest_date
            FROM public.batch_harvests bh
            JOIN public.harvests h ON h.id = bh.harvest_id
            JOIN public.hives hv ON hv.id = h.hive_id
            JOIN public.apiaries a ON a.id = hv.apiary_id
            WHERE bh.batch_id = :batchId
            ORDER BY h.harvest_date DESC NULLS LAST, h.harvest_code
            LIMIT 1
            """;

    static final String EVENTS_SQL = """
            SELECT event_type, description, occurred_at
            FROM public.batch_events
            WHERE batch_id = :batchId
            ORDER BY occurred_at ASC, created_at ASC
            """;

    static final String BLOCKCHAIN_SQL = """
            SELECT br.data_hash, br.hash_algorithm, br.snapshot_version,
                   br.snapshot_json::text AS snapshot_json,
                   ba.status AS anchor_status, ba.network, ba.contract_address, ba.transaction_hash,
                   ba.block_number, ba.confirmation_count, ba.verified_at, ba.error_message,
                   o.status AS outbox_status, o.last_error AS outbox_last_error
            FROM public.blockchain_records br
            LEFT JOIN LATERAL (
                SELECT a.*
                FROM public.blockchain_anchors a
                WHERE a.blockchain_record_id = br.id
                ORDER BY a.created_at DESC, a.id DESC
                LIMIT 1
            ) ba ON TRUE
            LEFT JOIN public.blockchain_outbox o ON o.blockchain_record_id = br.id
            WHERE br.batch_id = :batchId
            ORDER BY br.snapshot_version DESC, br.created_at DESC
            LIMIT 1
            """;

    private static final Duration VERIFY_TTL = Duration.ofSeconds(30);

    private final JdbcClient jdbc;
    private final BatchSnapshotService snapshots;
    private final CacheService cache;
    private final OnChainVerificationService onChain;

    public PublicVerificationService(JdbcClient jdbc, ObjectMapper mapper) {
        this(jdbc, mapper, CacheService.disabled(), new BatchSnapshotService(jdbc, mapper), null);
    }

    public PublicVerificationService(JdbcClient jdbc, ObjectMapper mapper, CacheService cache, BatchSnapshotService snapshots) {
        this(jdbc, mapper, cache, snapshots, null);
    }

    @Autowired
    public PublicVerificationService(
            JdbcClient jdbc,
            ObjectMapper mapper,
            CacheService cache,
            BatchSnapshotService snapshots,
            @Nullable OnChainVerificationService onChain) {
        this.jdbc = jdbc;
        this.snapshots = snapshots;
        this.cache = cache;
        this.onChain = onChain;
    }

    public PublicBatch verify(String batchCode) {
        return cache.getOrLoad("public", "verify:" + batchCode, VERIFY_TTL,
                new TypeReference<PublicBatch>() {}, () -> loadVerify(batchCode));
    }

    private PublicBatch loadVerify(String batchCode) {
        Map<String, Object> batch = jdbc.sql(BATCH_SQL)
                .param("code", batchCode)
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));

        UUID batchId = (UUID) batch.get("id");
        Map<String, Object> originRow = jdbc.sql(ORIGIN_SQL)
                .param("batchId", batchId)
                .query().listOfRows().stream().findFirst()
                .orElse(Map.of());

        List<PublicEvent> events = jdbc.sql(EVENTS_SQL)
                .param("batchId", batchId)
                .query((rs, rowNum) -> new PublicEvent(
                        rs.getString("event_type"),
                        rs.getString("description"),
                        instant(rs, "occurred_at")
                )).list();

        PublicBlockchain proof = loadBlockchain(batchId, (String) batch.get("batch_code"));
        return new PublicBatch(
                (String) batch.get("batch_code"),
                (UUID) batch.get("public_id"),
                (String) batch.get("status"),
                localDate(originRow.get("harvest_date")),
                (BigDecimal) batch.get("total_quantity_kg"),
                new PublicOrigin(
                        (String) originRow.get("apiary_name"),
                        (String) originRow.get("hive_code"),
                        (String) originRow.get("location")
                ),
                events,
                proof.status(),
                Boolean.TRUE.equals(batch.get("is_sample")),
                proof
        );
    }

    String blockchainStatus(UUID batchId) {
        return loadBlockchain(batchId, null).status();
    }

    private PublicBlockchain loadBlockchain(UUID batchId, String batchCode) {
        return jdbc.sql(BLOCKCHAIN_SQL)
                .param("batchId", batchId)
                .query((rs, rowNum) -> {
                    String dataHash = rs.getString("data_hash");
                    String storedSnapshotHash = snapshots.hashStored(rs.getString("snapshot_json"));
                    String anchorStatus = rs.getString("anchor_status");
                    Instant verifiedAt = instant(rs, "verified_at");
                    String currentSnapshotHash = null;
                    if ("confirmed".equalsIgnoreCase(anchorStatus)
                            && dataHash != null
                            && dataHash.equals(storedSnapshotHash)
                            && verifiedAt != null) {
                        currentSnapshotHash = snapshots.build(batchId).dataHash();
                    }
                    BlockchainProofEvaluator.ProofResult proof = BlockchainProofEvaluator.evaluate(
                            true, dataHash, storedSnapshotHash, currentSnapshotHash,
                            anchorStatus, verifiedAt, rs.getString("error_message"),
                            rs.getString("outbox_status"), rs.getString("outbox_last_error"));
                    String status = proof.status();
                    boolean verified = proof.verified();
                    String reason = proof.reason();
                    String contractAddress = rs.getString("contract_address");
                    Integer snapshotVersion = (Integer) rs.getObject("snapshot_version");
                    if (verified && onChain != null && onChain.enabled() && batchCode != null
                            && snapshotVersion != null) {
                        OnChainVerificationService.Result check = onChain.verify(
                                batchCode, dataHash, snapshotVersion.longValue(), contractAddress);
                        switch (check.outcome()) {
                            case CONFIRMED -> {
                                // Independently confirmed against the live contract.
                            }
                            case MISMATCH -> {
                                status = "verification_failed";
                                verified = false;
                                reason = "The on-chain registry does not match the recorded snapshot fingerprint.";
                            }
                            case UNAVAILABLE -> {
                                status = "verification_unavailable";
                                verified = false;
                                reason = "On-chain verification is temporarily unavailable; try again shortly.";
                            }
                        }
                    }
                    return new PublicBlockchain(
                            status,
                            dataHash,
                            rs.getString("hash_algorithm"),
                            snapshotVersion,
                            verified,
                            rs.getString("network"),
                            contractAddress,
                            rs.getString("transaction_hash"),
                            rs.getObject("block_number") == null ? null : rs.getLong("block_number"),
                            rs.getObject("confirmation_count") == null ? null : rs.getInt("confirmation_count"),
                            verifiedAt,
                            reason
                    );
                }).list().stream().findFirst()
                .orElse(new PublicBlockchain("not_anchored", null, null, null, false,
                        null, null, null, null, null, null, null));
    }

    String recomputeHash(String snapshotJson) {
        return snapshots.hashStored(snapshotJson);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /** harvests.harvest_date is timestamptz; normalize to a UTC calendar date. */
    static LocalDate localDate(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toInstant().atOffset(ZoneOffset.UTC).toLocalDate();
        }
        if (value instanceof OffsetDateTime dateTime) {
            return dateTime.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate();
        }
        if (value instanceof Instant instant) {
            return instant.atOffset(ZoneOffset.UTC).toLocalDate();
        }
        return LocalDate.parse(value.toString().substring(0, 10));
    }
}

