package com.honeychain.notification;

import com.honeychain.batch.BatchDtos.BatchSummary;
import com.honeychain.batch.BatchService;
import com.honeychain.hive.HiveDtos.Hive;
import com.honeychain.hive.HiveService;
import com.honeychain.notification.NotificationDtos.NotificationItem;
import com.honeychain.notification.NotificationDtos.NotificationList;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds the dashboard notification feed from ownership-scoped, already-authoritative
 * application data. Notifications are derived, not stored twice: hives and batches come
 * from their existing services (so ownership filters, sample flags, and blockchain proof
 * status match the rest of the API), while harvest-goal threshold events are read from
 * the audit table that records them idempotently.
 */
@Service
@Transactional(readOnly = true)
public class NotificationService {

    static final String OWNER_FILTER = "a.created_by = CAST(:uid AS uuid)";

    static final String GOAL_NOTIFICATIONS_SQL = """
            SELECT e.id, e.threshold_percent, e.progress_percent, e.estimated_increase_kg,
                   e.smoothed_weight_kg, e.notified_at, g.target_kg,
                   h.id AS hive_id, h.hive_code
            FROM public.hive_harvest_goal_events e
            JOIN public.hive_harvest_goals g ON g.id = e.goal_id
            JOIN public.hives h ON h.id = g.hive_id
            JOIN public.apiaries a ON a.id = h.apiary_id
            WHERE a.created_by = CAST(:uid AS uuid)
              AND g.status = 'active'
            ORDER BY e.notified_at DESC, e.id DESC
            LIMIT 50
            """;

    private static final Set<String> DEVICE_ALERT_STATUSES = Set.of(
            "disconnected", "stale", "awaiting_first_communication");

    private static final int MAX_NOTIFICATIONS = 60;

    private final JdbcClient jdbc;
    private final HiveService hives;
    private final BatchService batches;

    public NotificationService(JdbcClient jdbc, HiveService hives, BatchService batches) {
        this.jdbc = jdbc;
        this.hives = hives;
        this.batches = batches;
    }

    public NotificationList list(String uid) {
        List<NotificationItem> items = new ArrayList<>();

        List<Hive> ownedHives = hives.list(uid);
        if (ownedHives != null) {
            for (Hive hive : ownedHives) {
                // Sample records are demonstration data and must never raise live alerts.
                if (hive == null || hive.isSample()) continue;
                addHiveStatus(items, hive);
                addDeviceStatus(items, hive);
            }
        }

        var batchList = batches.list(uid);
        if (batchList != null && batchList.batches() != null) {
            for (BatchSummary batch : batchList.batches()) {
                if (batch == null || batch.isSample()) continue;
                addBatchProof(items, batch);
            }
        }

        items.addAll(goalNotifications(uid));

        items.sort(Comparator
                .comparingInt((NotificationItem item) -> severityRank(item.severity()))
                .thenComparing(NotificationItem::createdAt, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(NotificationItem::id));

        if (items.size() > MAX_NOTIFICATIONS) {
            return new NotificationList(List.copyOf(items.subList(0, MAX_NOTIFICATIONS)));
        }
        return new NotificationList(List.copyOf(items));
    }

    private static void addHiveStatus(List<NotificationItem> items, Hive hive) {
        String status = lower(hive.status());
        if (!"warning".equals(status) && !"critical".equals(status)) return;
        items.add(new NotificationItem(
                "hive-status:" + hive.id() + ":" + status,
                "hive_status",
                "critical".equals(status) ? "critical" : "warning",
                hive.hiveCode() + " needs attention",
                "Hive status is " + status + ".",
                "/hives/" + hive.id(),
                latestHiveActivity(hive)
        ));
    }

    private static void addDeviceStatus(List<NotificationItem> items, Hive hive) {
        if (hive.deviceId() == null) return;
        String status = lower(hive.deviceStatus());
        if (!DEVICE_ALERT_STATUSES.contains(status)) return;

        String title;
        String message;
        switch (status) {
            case "awaiting_first_communication" -> {
                title = hive.hiveCode() + " sensor awaiting data";
                message = "Device claimed but has not sent data yet.";
            }
            case "stale" -> {
                title = hive.hiveCode() + " sensor stale";
                message = "No recent sensor communication.";
            }
            default -> {
                title = hive.hiveCode() + " sensor offline";
                message = "No recent server communication. Check device power, Wi-Fi, and token.";
            }
        }

        Instant at = hive.lastSeenAt() != null ? hive.lastSeenAt() : latestHiveActivity(hive);
        long stamp = at == null ? 0L : at.getEpochSecond();
        items.add(new NotificationItem(
                "device-status:" + hive.id() + ":" + status + ":" + stamp,
                "device_connectivity",
                "warning",
                title,
                message,
                "/hives/" + hive.id(),
                at
        ));
    }

    private static void addBatchProof(List<NotificationItem> items, BatchSummary batch) {
        String status = lower(batch.blockchainStatus());
        boolean pending = "pending".equals(status) || "submitted".equals(status);
        boolean failed = "failed".equals(status) || "mismatch".equals(status)
                || "verification_failed".equals(status);
        if (!pending && !failed) return;

        String title;
        String message;
        String severity;
        if ("pending".equals(status)) {
            severity = "info";
            title = batch.batchCode() + " verification pending";
            message = "Blockchain anchoring is queued and waiting for the worker.";
        } else if ("submitted".equals(status)) {
            severity = "info";
            title = batch.batchCode() + " verification pending";
            message = "Transaction submitted; waiting for confirmations.";
        } else {
            severity = "critical";
            switch (status) {
                case "mismatch" -> {
                    title = batch.batchCode() + " proof mismatch";
                    message = "The anchored fingerprint does not match the current batch record.";
                }
                case "verification_failed" -> {
                    title = batch.batchCode() + " verification failed";
                    message = "The on-chain proof could not be verified.";
                }
                default -> {
                    title = batch.batchCode() + " anchoring failed";
                    message = "The last anchoring attempt failed. Re-anchor current data from the batch page.";
                }
            }
        }

        Instant at = batch.updatedAt() != null ? batch.updatedAt() : batch.createdAt();
        long stamp = at == null ? 0L : at.toEpochMilli();
        items.add(new NotificationItem(
                "batch-proof:" + batch.id() + ":" + status + ":" + stamp,
                "batch_proof",
                severity,
                title,
                message,
                "/batches/" + batch.id(),
                at
        ));
    }

    private List<NotificationItem> goalNotifications(String uid) {
        List<Map<String, Object>> rows = jdbc.sql(GOAL_NOTIFICATIONS_SQL)
                .param("uid", uid)
                .query()
                .listOfRows();

        List<NotificationItem> items = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            long eventId = longValue(row.get("id"));
            int threshold = intValue(row.get("threshold_percent"));
            BigDecimal progress = decimal(row.get("progress_percent"));
            BigDecimal target = decimal(row.get("target_kg"));
            UUID hiveId = uuid(row.get("hive_id"));
            String hiveCode = string(row.get("hive_code"));
            Instant notifiedAt = instant(row.get("notified_at"));
            if (hiveId == null || notifiedAt == null) continue;

            boolean reached = threshold >= 100;
            String percent = progress == null ? String.valueOf(threshold)
                    : progress.setScale(0, RoundingMode.HALF_UP).toPlainString();
            String targetKg = target == null ? "configured" : target.stripTrailingZeros().toPlainString();
            String title = reached
                    ? hiveCode + " harvest goal reached"
                    : hiveCode + " harvest goal at 95%";
            String message = reached
                    ? "Estimated honey accumulation reached " + percent + "% of the " + targetKg
                        + " kg target. No harvest or batch is created until you confirm."
                    : "Estimated honey accumulation reached " + percent + "% of the " + targetKg
                        + " kg target. Inspect the hive before harvesting.";

            items.add(new NotificationItem(
                    "harvest-goal:" + eventId,
                    "harvest_goal",
                    reached ? "success" : "warning",
                    title,
                    message,
                    "/hives/" + hiveId,
                    notifiedAt
            ));
        }
        return items;
    }

    private static Instant latestHiveActivity(Hive hive) {
        if (hive.latestReading() != null && hive.latestReading().recordedAt() != null) {
            return hive.latestReading().recordedAt();
        }
        if (hive.lastTelemetryAt() != null) return hive.lastTelemetryAt();
        return hive.lastSeenAt();
    }

    private static int severityRank(String severity) {
        if (severity == null) return 5;
        return switch (severity) {
            case "critical" -> 0;
            case "warning" -> 1;
            case "success" -> 2;
            case "info" -> 3;
            default -> 4;
        };
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase();
    }

    private static BigDecimal decimal(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal decimal) return decimal;
        if (value instanceof Number number) return BigDecimal.valueOf(number.doubleValue());
        return new BigDecimal(value.toString());
    }

    private static int intValue(Object value) {
        return value instanceof Number number ? number.intValue() : 0;
    }

    private static long longValue(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }

    private static String string(Object value) {
        return value == null ? null : value.toString();
    }

    private static UUID uuid(Object value) {
        if (value instanceof UUID id) return id;
        return value == null ? null : UUID.fromString(value.toString());
    }

    private static Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant instant) return instant;
        if (value instanceof OffsetDateTime dateTime) return dateTime.toInstant();
        if (value instanceof Timestamp timestamp) return timestamp.toInstant();
        return Instant.parse(value.toString());
    }
}
