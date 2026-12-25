package com.honeychain.batch;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.honeychain.cache.CacheService;
import com.honeychain.batch.BatchDtos.BatchBlockchain;
import com.honeychain.batch.BatchDtos.BatchDetail;
import com.honeychain.batch.BatchDtos.BatchEvent;
import com.honeychain.batch.BatchDtos.BatchHarvest;
import com.honeychain.batch.BatchDtos.BatchList;
import com.honeychain.batch.BatchDtos.BatchQuality;
import com.honeychain.batch.BatchDtos.BatchSummary;
import com.honeychain.common.DeviceAuthService;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class BatchService {

    static final String LIST_SQL = """
            SELECT b.id, b.batch_code, b.public_id, b.status, b.total_quantity_kg,
                   b.created_at, b.updated_at,
                   b.batch_code LIKE 'HNY-SAMPLE-%' AS is_sample,
                   src.hive_id AS source_hive_id,
                   src.hive_code AS source_hive_code,
                   src.harvest_date,
                   COALESCE(qs.result, 'pending') AS quality_status,
                   COALESCE(ba.status, 'not_anchored') AS blockchain_status
            FROM public.honey_batches b
            LEFT JOIN LATERAL (
                SELECT hv.id AS hive_id, hv.hive_code, h.harvest_date
                FROM public.batch_harvests bh
                JOIN public.harvests h ON h.id = bh.harvest_id
                JOIN public.hives hv ON hv.id = h.hive_id
                WHERE bh.batch_id = b.id
                ORDER BY h.harvest_date DESC NULLS LAST, h.harvest_code
                LIMIT 1
            ) src ON TRUE
            LEFT JOIN LATERAL (
                SELECT result
                FROM public.batch_quality_screenings
                WHERE batch_id = b.id
                ORDER BY screened_at DESC NULLS LAST, id DESC
                LIMIT 1
            ) qs ON TRUE
            LEFT JOIN LATERAL (
                SELECT ba.status
                FROM public.blockchain_records br
                JOIN public.blockchain_anchors ba ON ba.blockchain_record_id = br.id
                WHERE br.batch_id = b.id
                ORDER BY ba.created_at DESC NULLS LAST, br.snapshot_version DESC, br.created_at DESC
                LIMIT 1
            ) ba ON TRUE
            WHERE b.created_by = CAST(:uid AS uuid)
            ORDER BY b.created_at DESC, b.batch_code
            """;

    static final String DETAIL_SQL = """
            SELECT b.id, b.batch_code, b.public_id, b.status, b.total_quantity_kg,
                   b.created_at, b.updated_at,
                   b.batch_code LIKE 'HNY-SAMPLE-%' AS is_sample,
                   src.hive_id AS source_hive_id,
                   src.hive_code AS source_hive_code,
                   src.harvest_date,
                   COALESCE(qs.result, 'pending') AS quality_status,
                   COALESCE(ba.status, 'not_anchored') AS blockchain_status
            FROM public.honey_batches b
            LEFT JOIN LATERAL (
                SELECT hv.id AS hive_id, hv.hive_code, h.harvest_date
                FROM public.batch_harvests bh
                JOIN public.harvests h ON h.id = bh.harvest_id
                JOIN public.hives hv ON hv.id = h.hive_id
                WHERE bh.batch_id = b.id
                ORDER BY h.harvest_date DESC NULLS LAST, h.harvest_code
                LIMIT 1
            ) src ON TRUE
            LEFT JOIN LATERAL (
                SELECT result
                FROM public.batch_quality_screenings
                WHERE batch_id = b.id
                ORDER BY screened_at DESC NULLS LAST, id DESC
                LIMIT 1
            ) qs ON TRUE
            LEFT JOIN LATERAL (
                SELECT ba.status
                FROM public.blockchain_records br
                JOIN public.blockchain_anchors ba ON ba.blockchain_record_id = br.id
                WHERE br.batch_id = b.id
                ORDER BY ba.created_at DESC NULLS LAST, br.snapshot_version DESC, br.created_at DESC
                LIMIT 1
            ) ba ON TRUE
            WHERE b.id = CAST(:id AS uuid)
              AND b.created_by = CAST(:uid AS uuid)
            """;

    static final String HARVESTS_SQL = """
            SELECT h.harvest_code, hv.hive_code, h.harvest_date, bh.quantity_used_kg AS quantity_kg
            FROM public.batch_harvests bh
            JOIN public.harvests h ON h.id = bh.harvest_id
            JOIN public.hives hv ON hv.id = h.hive_id
            WHERE bh.batch_id = CAST(:id AS uuid)
            ORDER BY h.harvest_date DESC NULLS LAST, h.harvest_code
            """;

    static final String EVENTS_SQL = """
            SELECT event_type, description, source, occurred_at
            FROM public.batch_events
            WHERE batch_id = CAST(:id AS uuid)
            ORDER BY occurred_at ASC, created_at ASC
            """;

    static final String SCREENINGS_SQL = """
            SELECT id, moisture_percent, ph, conductivity, result, screening_method, confidence, screened_at
            FROM public.batch_quality_screenings
            WHERE batch_id = CAST(:id AS uuid)
            ORDER BY screened_at DESC NULLS LAST, id DESC
            """;

    static final String TESTS_SQL = """
            SELECT id, moisture_percent, ph, hmf, conductivity, purity_status, lab_name, tested_at
            FROM public.quality_tests
            WHERE batch_id = CAST(:id AS uuid)
            ORDER BY tested_at DESC NULLS LAST, id DESC
            """;

    static final String BLOCKCHAIN_SQL = """
            SELECT br.data_hash, br.hash_algorithm, br.snapshot_version, br.snapshot_json::text AS snapshot_json,
                   ba.status AS anchor_status
            FROM public.blockchain_records br
            LEFT JOIN public.blockchain_anchors ba ON ba.blockchain_record_id = br.id
            WHERE br.batch_id = CAST(:id AS uuid)
            ORDER BY br.snapshot_version DESC, br.created_at DESC, ba.created_at DESC NULLS LAST
            LIMIT 1
            """;

    private static final Duration CACHE_TTL = Duration.ofSeconds(30);

    private final JdbcClient jdbc;
    private final ObjectMapper canonical;
    private final CacheService cache;

    public BatchService(JdbcClient jdbc, ObjectMapper mapper) {
        this(jdbc, mapper, CacheService.disabled());
    }

    @Autowired
    public BatchService(JdbcClient jdbc, ObjectMapper mapper, CacheService cache) {
        this.jdbc = jdbc;
        this.canonical = mapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        this.cache = cache;
    }

    public BatchList list(String uid) {
        return cache.getOrLoad(uid, "batches:list", CACHE_TTL,
                new TypeReference<BatchList>() {},
                () -> {
                    List<BatchSummary> batches = jdbc.sql(LIST_SQL)
                            .param("uid", uid)
                            .query((rs, rowNum) -> summary(rs)).list();
                    return new BatchList(batches);
                });
    }

    public BatchDetail get(UUID id, String uid) {
        return cache.getOrLoad(uid, "batches:" + id, CACHE_TTL,
                new TypeReference<BatchDetail>() {},
                () -> loadDetail(id, uid));
    }

    private BatchDetail loadDetail(UUID id, String uid) {
        BatchSummary summary = jdbc.sql(DETAIL_SQL)
                .param("id", id)
                .param("uid", uid)
                .query((rs, rowNum) -> summary(rs)).list().stream()
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));

        List<BatchHarvest> harvests = jdbc.sql(HARVESTS_SQL)
                .param("id", id)
                .query((rs, rowNum) -> new BatchHarvest(
                        rs.getString("harvest_code"),
                        rs.getString("hive_code"),
                        localDate(rs.getObject("harvest_date")),
                        decimal(rs, "quantity_kg")
                )).list();

        List<BatchEvent> events = jdbc.sql(EVENTS_SQL)
                .param("id", id)
                .query((rs, rowNum) -> new BatchEvent(
                        rs.getString("event_type"),
                        rs.getString("description"),
                        rs.getString("source"),
                        instant(rs, "occurred_at")
                )).list();

        BatchQuality quality = new BatchQuality(
                jdbc.sql(SCREENINGS_SQL).param("id", id).query().listOfRows(),
                jdbc.sql(TESTS_SQL).param("id", id).query().listOfRows()
        );

        BatchBlockchain blockchain = blockchain(id);
        return new BatchDetail(
                summary.id(), summary.batchCode(), summary.publicId(), summary.status(),
                summary.totalQuantityKg(), summary.createdAt(), summary.updatedAt(),
                summary.isSample(), summary.sourceHiveId(), summary.sourceHiveCode(), summary.harvestDate(),
                summary.qualityStatus(), summary.blockchainStatus(), summary.qrStatus(),
                harvests, events, quality, blockchain
        );
    }

    private BatchSummary summary(ResultSet rs) throws SQLException {
        return new BatchSummary(
                uuid(rs, "id"),
                rs.getString("batch_code"),
                uuid(rs, "public_id"),
                rs.getString("status"),
                decimal(rs, "total_quantity_kg"),
                instant(rs, "created_at"),
                instant(rs, "updated_at"),
                rs.getBoolean("is_sample"),
                uuid(rs, "source_hive_id"),
                rs.getString("source_hive_code"),
                localDate(rs.getObject("harvest_date")),
                rs.getString("quality_status"),
                blockchainStatus(rs.getString("blockchain_status")),
                "not_generated"
        );
    }

    private BatchBlockchain blockchain(UUID batchId) {
        return jdbc.sql(BLOCKCHAIN_SQL)
                .param("id", batchId)
                .query((rs, rowNum) -> {
                    String dataHash = rs.getString("data_hash");
                    String anchorStatus = rs.getString("anchor_status");
                    String status = blockchainStatus(anchorStatus);
                    boolean verified = "confirmed".equals(status)
                            && dataHash != null
                            && dataHash.equals(recomputeHash(rs.getString("snapshot_json")));
                    return new BatchBlockchain(
                            status,
                            dataHash,
                            rs.getString("hash_algorithm"),
                            (Integer) rs.getObject("snapshot_version"),
                            verified
                    );
                }).list().stream().findFirst()
                .orElse(new BatchBlockchain("not_anchored", null, null, null, false));
    }

    static String blockchainStatus(String anchorStatus) {
        if (anchorStatus == null || anchorStatus.isBlank()) {
            return "not_anchored";
        }
        return anchorStatus;
    }

    String recomputeHash(String snapshotJson) {
        if (snapshotJson == null) {
            return null;
        }
        try {
            Object parsed = canonical.readValue(snapshotJson, Object.class);
            String canonicalJson = canonical.writeValueAsString(parsed);
            return DeviceAuthService.sha256Hex(canonicalJson);
        } catch (Exception e) {
            return null;
        }
    }

    private static UUID uuid(ResultSet rs, String column) throws SQLException {
        String value = rs.getString(column);
        return value == null ? null : UUID.fromString(value);
    }

    private static BigDecimal decimal(ResultSet rs, String column) throws SQLException {
        return rs.getBigDecimal(column);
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
