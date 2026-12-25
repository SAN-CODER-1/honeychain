package com.honeychain.publicapi;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.honeychain.cache.CacheService;
import com.honeychain.common.DeviceAuthService;
import com.honeychain.publicapi.PublicDtos.PublicBatch;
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
            SELECT br.data_hash, br.snapshot_json::text AS snapshot_json, ba.status
            FROM public.blockchain_records br
            LEFT JOIN public.blockchain_anchors ba ON ba.blockchain_record_id = br.id
            WHERE br.batch_id = :batchId
            ORDER BY br.snapshot_version DESC, br.created_at DESC, ba.created_at DESC NULLS LAST
            LIMIT 1
            """;

    private static final Duration VERIFY_TTL = Duration.ofSeconds(30);

    private final JdbcClient jdbc;
    private final ObjectMapper canonical;
    private final CacheService cache;

    public PublicVerificationService(JdbcClient jdbc, ObjectMapper mapper) {
        this(jdbc, mapper, CacheService.disabled());
    }

    @Autowired
    public PublicVerificationService(JdbcClient jdbc, ObjectMapper mapper, CacheService cache) {
        this.jdbc = jdbc;
        this.canonical = mapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
        this.cache = cache;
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
                blockchainStatus(batchId),
                Boolean.TRUE.equals(batch.get("is_sample"))
        );
    }

    String blockchainStatus(UUID batchId) {
        return jdbc.sql(BLOCKCHAIN_SQL)
                .param("batchId", batchId)
                .query((rs, rowNum) -> statusFromRecord(rs.getString("status"), rs.getString("data_hash"), rs.getString("snapshot_json")))
                .list().stream().findFirst()
                .orElse("not_anchored");
    }

    String statusFromRecord(String anchorStatus, String dataHash, String snapshotJson) {
        if (anchorStatus == null || anchorStatus.isBlank()) {
            return "not_anchored";
        }
        if ("confirmed".equals(anchorStatus) && dataHash != null && dataHash.equals(recomputeHash(snapshotJson))) {
            return "confirmed";
        }
        return anchorStatus;
    }

    String recomputeHash(String snapshotJson) {
        if (snapshotJson == null) {
            return null;
        }
        try {
            Object parsed = canonical.readValue(snapshotJson, Object.class);
            return DeviceAuthService.sha256Hex(canonical.writeValueAsString(parsed));
        } catch (Exception e) {
            return null;
        }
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

