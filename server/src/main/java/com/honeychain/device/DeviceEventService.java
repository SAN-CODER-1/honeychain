package com.honeychain.device;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DeviceEventService {

    private final JdbcClient jdbc;

    public DeviceEventService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void record(UUID deviceId, String deviceUid, UUID hiveId, String eventType,
                       String source, String severity, String message, Map<String, Object> metadata) {
        jdbc.sql("""
                INSERT INTO public.device_events
                    (device_id, device_uid, hive_id, event_type, event_time, source, severity, message, metadata)
                VALUES (:device_id, :device_uid, :hive_id, :event_type, :event_time, :source, :severity, :message, CAST(:metadata AS jsonb))
                """)
                .param("device_id", deviceId)
                .param("device_uid", deviceUid)
                .param("hive_id", hiveId)
                .param("event_type", eventType)
                .param("event_time", Timestamp.from(Instant.now()))
                .param("source", source == null ? "backend" : source)
                .param("severity", severity == null ? "info" : severity)
                .param("message", message)
                .param("metadata", toJson(metadata))
                .update();
    }

    /**
     * Avoid noisy duplicates for high-frequency events (e.g. heartbeat/telemetry).
     */
    public void recordIfNoRecent(UUID deviceId, String eventType, int windowSeconds,
                                 String source, String severity, String message, Map<String, Object> metadata,
                                 String deviceUid, UUID hiveId) {
        Boolean exists = jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM public.device_events
                    WHERE device_id = :device_id
                      AND event_type = :event_type
                      AND recorded_at >= now() - (:window_seconds * interval '1 second')
                )
                """)
                .param("device_id", deviceId)
                .param("event_type", eventType)
                .param("window_seconds", windowSeconds)
                .query(Boolean.class)
                .single();
        if (Boolean.TRUE.equals(exists)) return;
        record(deviceId, deviceUid, hiveId, eventType, source, severity, message, metadata);
    }

    public List<DeviceHistoryDtos.DeviceEvent> listForDevice(UUID deviceId, UUID userId, int limit, int offset) {
        UUID owned = jdbc.sql("""
                SELECT d.id
                FROM public.devices d
                JOIN public.hives h ON h.id = d.hive_id
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE d.id = :id AND a.created_by = :uid
                """)
                .param("id", deviceId)
                .param("uid", userId)
                .query(UUID.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found"));

        int safeLimit = Math.max(1, Math.min(limit, 200));
        int safeOffset = Math.max(0, offset);
        return jdbc.sql("""
                SELECT id, device_id, device_uid, hive_id, event_type, event_time, recorded_at, source, severity, message
                FROM public.device_events
                WHERE device_id = :id
                ORDER BY recorded_at DESC
                LIMIT :limit OFFSET :offset
                """)
                .param("id", owned)
                .param("limit", safeLimit)
                .param("offset", safeOffset)
                .query((rs, rowNum) -> new DeviceHistoryDtos.DeviceEvent(
                        rs.getObject("id", UUID.class),
                        rs.getObject("device_id", UUID.class),
                        rs.getString("device_uid"),
                        rs.getObject("hive_id", UUID.class),
                        rs.getString("event_type"),
                        rs.getObject("event_time", java.time.OffsetDateTime.class) == null ? null : rs.getObject("event_time", java.time.OffsetDateTime.class).toInstant(),
                        rs.getObject("recorded_at", java.time.OffsetDateTime.class) == null ? null : rs.getObject("recorded_at", java.time.OffsetDateTime.class).toInstant(),
                        rs.getString("source"),
                        rs.getString("severity"),
                        rs.getString("message"),
                        Map.of()
                ))
                .list();
    }

    private static String toJson(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) return "{}";
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : metadata.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(escape(e.getKey())).append('"').append(':');
            Object v = e.getValue();
            if (v == null) sb.append("null");
            else if (v instanceof Number || v instanceof Boolean) sb.append(v.toString());
            else sb.append('"').append(escape(String.valueOf(v))).append('"');
        }
        sb.append('}');
        return sb.toString();
    }

        private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ").replace("\r", " ");
    }
}
