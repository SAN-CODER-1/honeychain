package com.honeychain.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.honeychain.cache.CacheService;
import com.honeychain.common.DeviceAuthService;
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
 * (not included) submits the hash on-chain and writes blockchain_anchors.
 */
@Service
public class BlockchainService {

    private final JdbcClient jdbc;
    private final ObjectMapper canonical;
    private final CacheService cache;

    public BlockchainService(JdbcClient jdbc, ObjectMapper mapper) {
        this(jdbc, mapper, CacheService.disabled());
    }

    @Autowired
    public BlockchainService(JdbcClient jdbc, ObjectMapper mapper, CacheService cache) {
        this.jdbc = jdbc;
        this.canonical = mapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        this.cache = cache;
    }

    @Transactional
    public Map<String, Object> createRecord(UUID batchId, String userId) {
        var batch = jdbc.sql("""
                SELECT b.batch_code, b.public_id, b.total_quantity_kg, b.status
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

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("batch", batch);
        snapshot.put("harvests", jdbc.sql("""
                SELECT h.harvest_code, h.harvest_date, h.hive_id, bh.quantity_used_kg
                FROM public.batch_harvests bh JOIN public.harvests h ON h.id = bh.harvest_id
                WHERE bh.batch_id = :b ORDER BY h.harvest_code
                """).param("b", batchId).query().listOfRows());
        snapshot.put("screenings", jdbc.sql("""
                SELECT moisture_percent, ph, conductivity, result, screening_method, confidence, screened_at
                FROM public.batch_quality_screenings WHERE batch_id = :b ORDER BY screened_at, id
                """).param("b", batchId).query().listOfRows());
        snapshot.put("quality_tests", jdbc.sql("""
                SELECT moisture_percent, ph, hmf, conductivity, purity_status, lab_name, tested_at
                FROM public.quality_tests WHERE batch_id = :b ORDER BY tested_at, id
                """).param("b", batchId).query().listOfRows());
        snapshot.put("processing", jdbc.sql("""
                SELECT processing_type, input_kg, output_kg, temperature, processed_at
                FROM public.processing_records WHERE batch_id = :b ORDER BY processed_at, id
                """).param("b", batchId).query().listOfRows());
        snapshot.put("packaging", jdbc.sql("""
                SELECT package_code, package_size_g, package_count, packaging_date
                FROM public.packaging_lots WHERE batch_id = :b ORDER BY package_code
                """).param("b", batchId).query().listOfRows());

        String json;
        try {
            json = canonical.writeValueAsString(snapshot);
        } catch (Exception e) {
            throw new IllegalStateException("Could not serialize snapshot", e);
        }
        String hash = DeviceAuthService.sha256Hex(json);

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
        return Map.of("blockchain_record_id", recordId, "data_hash", hash, "snapshot_version", version);
    }
}
