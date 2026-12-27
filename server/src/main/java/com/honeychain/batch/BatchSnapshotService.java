package com.honeychain.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.honeychain.common.DeviceAuthService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Builds the deterministic, privacy-safe snapshot of a honey batch and computes
 * its SHA-256 fingerprint. Only allowlisted batch traceability fields are included.
 */
@Service
public class BatchSnapshotService {

    static final String BATCH_SQL = """
            SELECT batch_code, public_id, status, total_quantity_kg
            FROM public.honey_batches
            WHERE id = CAST(:b AS uuid)
            """;

    static final String HARVESTS_SQL = """
            SELECT h.harvest_code, h.harvest_date, h.hive_id, bh.quantity_used_kg
            FROM public.batch_harvests bh
            JOIN public.harvests h ON h.id = bh.harvest_id
            WHERE bh.batch_id = CAST(:b AS uuid)
            ORDER BY h.harvest_code, h.id
            """;

    static final String SCREENINGS_SQL = """
            SELECT moisture_percent, ph, conductivity, result, screening_method, confidence, screened_at
            FROM public.batch_quality_screenings
            WHERE batch_id = CAST(:b AS uuid)
            ORDER BY screened_at NULLS LAST, id
            """;

    static final String TESTS_SQL = """
            SELECT moisture_percent, ph, hmf, conductivity, purity_status, lab_name, tested_at
            FROM public.quality_tests
            WHERE batch_id = CAST(:b AS uuid)
            ORDER BY tested_at NULLS LAST, id
            """;

    static final String PROCESSING_SQL = """
            SELECT processing_type, input_kg, output_kg, temperature, processed_at
            FROM public.processing_records
            WHERE batch_id = CAST(:b AS uuid)
            ORDER BY processed_at NULLS LAST, id
            """;

    static final String PACKAGING_SQL = """
            SELECT package_code, package_size_g, package_count, packaging_date
            FROM public.packaging_lots
            WHERE batch_id = CAST(:b AS uuid)
            ORDER BY package_code, id
            """;

    private final JdbcClient jdbc;
    private final ObjectMapper canonical;

    public BatchSnapshotService(JdbcClient jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.canonical = mapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    }

    @Transactional(readOnly = true)
    public Snapshot build(UUID batchId) {
        Map<String, Object> batch = jdbc.sql(BATCH_SQL).param("b", batchId)
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Batch not found"));

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("batch", map(
                "batch_code", text(batch.get("batch_code")),
                "public_id", text(batch.get("public_id")),
                "status", text(batch.get("status")),
                "total_quantity_kg", decimalText(batch.get("total_quantity_kg"))
        ));
        snapshot.put("harvests", jdbc.sql(HARVESTS_SQL).param("b", batchId)
                .query().listOfRows().stream()
                .map(row -> map(
                        "harvest_code", text(row.get("harvest_code")),
                        "harvest_date", dateText(row.get("harvest_date")),
                        "hive_id", text(row.get("hive_id")),
                        "quantity_used_kg", decimalText(row.get("quantity_used_kg"))))
                .toList());
        snapshot.put("screenings", jdbc.sql(SCREENINGS_SQL).param("b", batchId)
                .query().listOfRows().stream()
                .map(row -> map(
                        "moisture_percent", decimalText(row.get("moisture_percent")),
                        "ph", decimalText(row.get("ph")),
                        "conductivity", decimalText(row.get("conductivity")),
                        "result", text(row.get("result")),
                        "screening_method", text(row.get("screening_method")),
                        "confidence", decimalText(row.get("confidence")),
                        "screened_at", instantText(row.get("screened_at"))))
                .toList());
        snapshot.put("quality_tests", jdbc.sql(TESTS_SQL).param("b", batchId)
                .query().listOfRows().stream()
                .map(row -> map(
                        "moisture_percent", decimalText(row.get("moisture_percent")),
                        "ph", decimalText(row.get("ph")),
                        "hmf", decimalText(row.get("hmf")),
                        "conductivity", decimalText(row.get("conductivity")),
                        "purity_status", text(row.get("purity_status")),
                        "lab_name", text(row.get("lab_name")),
                        "tested_at", instantText(row.get("tested_at"))))
                .toList());
        snapshot.put("processing", jdbc.sql(PROCESSING_SQL).param("b", batchId)
                .query().listOfRows().stream()
                .map(row -> map(
                        "processing_type", text(row.get("processing_type")),
                        "input_kg", decimalText(row.get("input_kg")),
                        "output_kg", decimalText(row.get("output_kg")),
                        "temperature", decimalText(row.get("temperature")),
                        "processed_at", instantText(row.get("processed_at"))))
                .toList());
        snapshot.put("packaging", jdbc.sql(PACKAGING_SQL).param("b", batchId)
                .query().listOfRows().stream()
                .map(row -> map(
                        "package_code", text(row.get("package_code")),
                        "package_size_g", decimalText(row.get("package_size_g")),
                        "package_count", decimalText(row.get("package_count")),
                        "packaging_date", dateText(row.get("packaging_date"))))
                .toList());

        String json = toCanonicalJson(snapshot);
        return new Snapshot(json, DeviceAuthService.sha256Hex(json), snapshot);
    }

    /** Re-canonicalizes a stored snapshot JSON string without changing its semantics. */
    public String canonicalizeStored(String snapshotJson) {
        if (snapshotJson == null) {
            return null;
        }
        try {
            Object parsed = canonical.readValue(snapshotJson, Object.class);
            return canonical.writeValueAsString(parsed);
        } catch (Exception e) {
            return null;
        }
    }

    public String hashStored(String snapshotJson) {
        String canonicalJson = canonicalizeStored(snapshotJson);
        return canonicalJson == null ? null : DeviceAuthService.sha256Hex(canonicalJson);
    }

    private String toCanonicalJson(Object value) {
        try {
            return canonical.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Could not serialize batch snapshot", e);
        }
    }

    private static Map<String, Object> map(Object... keyValues) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            result.put((String) keyValues[i], keyValues[i + 1]);
        }
        return result;
    }

    private static String text(Object value) {
        if (value == null) return null;
        if (value instanceof UUID uuid) return uuid.toString();
        return value.toString();
    }

    static String decimalText(Object value) {
        if (value == null) return null;
        BigDecimal decimal;
        if (value instanceof BigDecimal d) {
            decimal = d;
        } else if (value instanceof Number number) {
            decimal = new BigDecimal(number.toString());
        } else {
            decimal = new BigDecimal(value.toString());
        }
        decimal = decimal.setScale(3, RoundingMode.HALF_UP).stripTrailingZeros();
        if (decimal.signum() == 0) {
            return "0";
        }
        return decimal.toPlainString();
    }

    static String instantText(Object value) {
        if (value == null) return null;
        Instant instant;
        if (value instanceof Instant i) {
            instant = i;
        } else if (value instanceof OffsetDateTime d) {
            instant = d.toInstant();
        } else if (value instanceof Timestamp t) {
            instant = t.toInstant();
        } else if (value instanceof LocalDateTime d) {
            instant = d.toInstant(ZoneOffset.UTC);
        } else {
            instant = Instant.parse(value.toString());
        }
        return instant.truncatedTo(ChronoUnit.MICROS).toString();
    }

    static String dateText(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDate d) return d.toString();
        if (value instanceof Timestamp t) return t.toInstant().atOffset(ZoneOffset.UTC).toLocalDate().toString();
        if (value instanceof OffsetDateTime d) return d.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate().toString();
        if (value instanceof Instant i) return i.atOffset(ZoneOffset.UTC).toLocalDate().toString();
        if (value instanceof LocalDateTime d) return d.toLocalDate().toString();
        return LocalDate.parse(value.toString().substring(0, 10)).toString();
    }

    public record Snapshot(String canonicalJson, String dataHash, Map<String, Object> snapshot) {}
}
