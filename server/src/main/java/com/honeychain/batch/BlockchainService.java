package com.honeychain.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.honeychain.cache.CacheService;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Builds a canonical JSON snapshot of a batch, hashes it (SHA-256), stores it in
 * blockchain_records and queues it in blockchain_outbox. A separate trusted worker
 * (enabled only when honeychain.blockchain.enabled=true) submits the hash
 * on-chain and writes blockchain_anchors.
 */
@Service
public class BlockchainService {

    private final JdbcClient jdbc;
    private final BatchSnapshotService snapshots;
    private final CacheService cache;

    public BlockchainService(JdbcClient jdbc, ObjectMapper mapper) {
        this(jdbc, mapper, CacheService.disabled(), new BatchSnapshotService(jdbc, mapper));
    }

    @Autowired
    public BlockchainService(JdbcClient jdbc, ObjectMapper mapper, CacheService cache, BatchSnapshotService snapshots) {
        this.jdbc = jdbc;
        this.snapshots = snapshots;
        this.cache = cache;
    }

    @Transactional
    public Map<String, Object> createRecord(UUID batchId, String userId) {
        Map<String, Object> batch = jdbc.sql("""
                SELECT b.batch_code
                FROM public.honey_batches b
                WHERE b.id = :b
                  AND (
                    b.created_by = CAST(:uid AS uuid)
                    OR EXISTS (
                        SELECT 1
                        FROM public.batch_harvests bh
                        JOIN public.harvests h ON h.id = bh.harvest_id
                        JOIN public.hives hv ON hv.id = h.hive_id
                        JOIN public.apiaries a ON a.id = hv.apiary_id
                        WHERE bh.batch_id = b.id
                          AND a.created_by = CAST(:uid AS uuid)
                    )
                  )
                FOR UPDATE OF b
                """).param("b", batchId).param("uid", userId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));

        String batchCode = String.valueOf(batch.get("batch_code"));
        if (batchCode.startsWith("HNY-SAMPLE-")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Sample batches cannot be anchored on-chain.");
        }

        BatchSnapshotService.Snapshot snapshot = snapshots.build(batchId);
        String json = snapshot.canonicalJson();
        String hash = snapshot.dataHash();

        Map<String, Object> latest = jdbc.sql("""
                SELECT br.id, br.data_hash, br.snapshot_version,
                       o.status AS outbox_status,
                       ba.status AS anchor_status
                FROM public.blockchain_records br
                LEFT JOIN public.blockchain_outbox o ON o.blockchain_record_id = br.id
                LEFT JOIN LATERAL (
                    SELECT a.status
                    FROM public.blockchain_anchors a
                    WHERE a.blockchain_record_id = br.id
                    ORDER BY a.created_at DESC, a.id DESC
                    LIMIT 1
                ) ba ON TRUE
                WHERE br.batch_id = :b
                ORDER BY br.snapshot_version DESC, br.created_at DESC
                LIMIT 1
                """).param("b", batchId).query().listOfRows().stream().findFirst().orElse(null);

        if (latest != null && hash.equals(latest.get("data_hash"))) {
            UUID existingId = (UUID) latest.get("id");
            String anchorStatus = latest.get("anchor_status") == null ? null : latest.get("anchor_status").toString();
            String outboxStatus = latest.get("outbox_status") == null ? null : latest.get("outbox_status").toString();
            boolean confirmedOrInFlight = "submitted".equals(outboxStatus)
                    || "completed".equals(outboxStatus)
                    || "confirmed".equals(anchorStatus)
                    || "submitted".equals(anchorStatus);
            if (confirmedOrInFlight) {
                cache.bump(userId);
                cache.bump("public");
                return result(existingId, hash, ((Number) latest.get("snapshot_version")).intValue(), "existing");
            }
            if ("pending".equals(outboxStatus) || "processing".equals(outboxStatus)) {
                cache.bump(userId);
                cache.bump("public");
                return result(existingId, hash, ((Number) latest.get("snapshot_version")).intValue(), "queued");
            }
            // Failed, missing, or inconsistent outbox: requeue the same immutable record.
            if (outboxStatus != null) {
                jdbc.sql("""
                        UPDATE public.blockchain_outbox
                        SET status = 'pending', attempts = 0, available_at = now(),
                            locked_at = NULL, last_error = NULL, updated_at = now()
                        WHERE blockchain_record_id = :r
                        """).param("r", existingId).update();
            } else {
                jdbc.sql("INSERT INTO public.blockchain_outbox (blockchain_record_id) VALUES (:r)")
                        .param("r", existingId).update();
            }
            cache.bump(userId);
            cache.bump("public");
            return result(existingId, hash, ((Number) latest.get("snapshot_version")).intValue(), "queued");
        }

        int version = jdbc.sql("SELECT COALESCE(MAX(snapshot_version), 0) + 1 FROM public.blockchain_records WHERE batch_id = :b")
                .param("b", batchId).query(Integer.class).single();

        UUID recordId = jdbc.sql("""
                INSERT INTO public.blockchain_records (batch_id, data_hash, snapshot_json, snapshot_version)
                VALUES (:b, :h, CAST(:j AS jsonb), :v) RETURNING id
                """).param("b", batchId).param("h", hash).param("j", json).param("v", version)
                .query(UUID.class).single();

        jdbc.sql("INSERT INTO public.blockchain_outbox (blockchain_record_id) VALUES (:r)")
                .param("r", recordId).update();

        jdbc.sql("""
                INSERT INTO public.batch_events (batch_id, event_type, description, event_data, source, actor_id)
                VALUES (:b, 'blockchain', 'Data snapshot hashed and queued for blockchain anchoring.',
                        jsonb_build_object('blockchain_record_id', CAST(:r AS text), 'data_hash', CAST(:h AS text)),
                        'user', CAST(:u AS uuid))
                """).param("b", batchId)
                .param("r", recordId.toString())
                .param("h", hash)
                .param("u", userId).update();

        cache.bump(userId);
        cache.bump("public");
        return result(recordId, hash, version, "queued");
    }

    private static Map<String, Object> result(UUID recordId, String hash, int version, String outcome) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("blockchain_record_id", recordId);
        result.put("data_hash", hash);
        result.put("snapshot_version", version);
        result.put("status", outcome);
        return result;
    }
}
