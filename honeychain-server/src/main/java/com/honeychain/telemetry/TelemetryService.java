package com.honeychain.telemetry;

import com.honeychain.telemetry.TelemetryDtos.DeviceHealth;
import com.honeychain.telemetry.TelemetryDtos.SensorAggregate;
import com.honeychain.telemetry.TelemetryDtos.SensorReading;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class TelemetryService {

    static final int MAX_LIMIT = 2000;

    static final RowMapper<SensorReading> READING_MAPPER = (rs, rowNum) -> new SensorReading(
            rs.getLong("id"),
            uuid(rs.getString("device_id")),
            uuid(rs.getString("hive_id")),
            rs.getBigDecimal("temperature"),
            rs.getBigDecimal("humidity"),
            rs.getBigDecimal("weight_kg"),
            (Boolean) rs.getObject("door_open"),
            instant(rs, "recorded_at"),
            instant(rs, "received_at")
    );

    static final RowMapper<SensorAggregate> AGGREGATE_MAPPER = (rs, rowNum) -> new SensorAggregate(
            rs.getLong("id"),
            uuid(rs.getString("device_id")),
            uuid(rs.getString("hive_id")),
            instant(rs, "window_start"),
            instant(rs, "window_end"),
            rs.getBigDecimal("temperature_avg"),
            rs.getBigDecimal("temperature_min"),
            rs.getBigDecimal("temperature_max"),
            (Integer) rs.getObject("temperature_sample_count"),
            rs.getBigDecimal("humidity_avg"),
            rs.getBigDecimal("humidity_min"),
            rs.getBigDecimal("humidity_max"),
            (Integer) rs.getObject("humidity_sample_count"),
            rs.getBigDecimal("weight_avg_kg"),
            rs.getBigDecimal("weight_min_kg"),
            rs.getBigDecimal("weight_max_kg"),
            (Integer) rs.getObject("weight_sample_count"),
            (Integer) rs.getObject("door_open_sample_count"),
            (Boolean) rs.getObject("last_door_open"),
            instant(rs, "last_recorded_at"),
            (Integer) rs.getObject("sample_count"),
            instant(rs, "calculated_at")
    );

    static final RowMapper<DeviceHealth> HEALTH_MAPPER = (rs, rowNum) -> new DeviceHealth(
            rs.getLong("id"),
            uuid(rs.getString("device_id")),
            rs.getBigDecimal("battery_voltage"),
            (Integer) rs.getObject("wifi_rssi"),
            (Integer) rs.getObject("battery_percentage"),
            (Integer) rs.getObject("signal_strength"),
            rs.getObject("uptime_seconds") == null ? null : rs.getLong("uptime_seconds"),
            rs.getString("device_status"),
            instant(rs, "recorded_at"),
            instant(rs, "received_at")
    );

    private final JdbcClient jdbc;

    public TelemetryService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<SensorReading> readings(UUID hiveId, UUID userId, Instant from, Instant to, int limit) {
        requireOwnedHive(hiveId, userId);
        return jdbc.sql("""
                SELECT r.id, r.device_id, r.hive_id, r.temperature, r.humidity, r.weight_kg,
                       r.door_open, r.recorded_at, r.received_at
                FROM public.sensor_readings r
                WHERE r.hive_id = :hiveId
                  AND r.recorded_at >= :from
                  AND r.recorded_at <= :to
                ORDER BY r.recorded_at ASC
                LIMIT :limit
                """)
                .param("hiveId", hiveId).param("from", at(from)).param("to", at(to)).param("limit", clamp(limit))
                .query(READING_MAPPER).list();
    }

    public List<SensorAggregate> aggregates(UUID hiveId, UUID userId, Instant from, Instant to, int limit) {
        requireOwnedHive(hiveId, userId);
        return jdbc.sql("""
                SELECT s.id, s.device_id, s.hive_id, s.window_start, s.window_end,
                       s.temperature_avg, s.temperature_min, s.temperature_max, s.temperature_sample_count,
                       s.humidity_avg, s.humidity_min, s.humidity_max, s.humidity_sample_count,
                       s.weight_avg_kg, s.weight_min_kg, s.weight_max_kg, s.weight_sample_count,
                       s.door_open_sample_count, s.last_door_open, s.last_recorded_at, s.sample_count, s.calculated_at
                FROM public.sensor_10min_aggregates s
                WHERE s.hive_id = :hiveId
                  AND s.window_start >= :from
                  AND s.window_start <= :to
                ORDER BY s.window_start ASC
                LIMIT :limit
                """)
                .param("hiveId", hiveId).param("from", at(from)).param("to", at(to)).param("limit", clamp(limit))
                .query(AGGREGATE_MAPPER).list();
    }

    public List<DeviceHealth> health(UUID deviceId, UUID userId, Instant from, Instant to, int limit) {
        requireOwnedDevice(deviceId, userId);
        return jdbc.sql("""
                SELECT h.id, h.device_id, h.battery_voltage, h.wifi_rssi, h.battery_percentage,
                       h.signal_strength, h.uptime_seconds, h.device_status, h.recorded_at, h.received_at
                FROM public.device_health h
                WHERE h.device_id = :deviceId
                  AND h.recorded_at >= :from
                  AND h.recorded_at <= :to
                ORDER BY h.recorded_at ASC
                LIMIT :limit
                """)
                .param("deviceId", deviceId).param("from", at(from)).param("to", at(to)).param("limit", clamp(limit))
                .query(HEALTH_MAPPER).list();
    }

    private void requireOwnedHive(UUID hiveId, UUID userId) {
        jdbc.sql("""
                SELECT h.id FROM public.hives h
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE h.id = :hiveId AND a.created_by = :uid
                """).param("hiveId", hiveId).param("uid", userId)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Hive not found"));
    }

    private void requireOwnedDevice(UUID deviceId, UUID userId) {
        jdbc.sql("""
                SELECT d.id FROM public.devices d
                JOIN public.hives h ON h.id = d.hive_id
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE d.id = :deviceId AND a.created_by = :uid
                """).param("deviceId", deviceId).param("uid", userId)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Device not found"));
    }

    static int clamp(int limit) {
        if (limit < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be >= 1");
        return Math.min(limit, MAX_LIMIT);
    }

    private static OffsetDateTime at(Instant instant) {
        return instant == null ? null : OffsetDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private static UUID uuid(String value) { return value == null ? null : UUID.fromString(value); }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
