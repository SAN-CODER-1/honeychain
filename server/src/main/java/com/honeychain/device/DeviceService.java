package com.honeychain.device;

import com.honeychain.cache.CacheService;
import com.honeychain.device.DeviceDtos.CreateRequest;
import com.honeychain.device.DeviceDtos.Device;
import com.honeychain.device.DeviceDtos.UpdateRequest;
import org.springframework.beans.factory.annotation.Autowired;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class DeviceService {

    private static final Set<String> ALLOWED_STATUSES = Set.of("active", "inactive", "maintenance", "offline");

    static final RowMapper<Device> MAPPER = (rs, rowNum) -> new Device(
            uuid(rs.getString("id")),
            rs.getString("device_code"),
            uuid(rs.getString("hive_id")),
            rs.getString("hive_name"),
            rs.getString("device_name"),
            rs.getString("status"),
            instant(rs, "last_seen_at"),
            instant(rs, "created_at"),
            instant(rs, "updated_at")
    );

    private final JdbcClient jdbc;
    private final CacheService cache;

    public DeviceService(JdbcClient jdbc) {
        this(jdbc, CacheService.disabled());
    }

    @Autowired
    public DeviceService(JdbcClient jdbc, CacheService cache) {
        this.jdbc = jdbc;
        this.cache = cache;
    }

    public List<Device> list(UUID userId, UUID hiveId) {
        if (hiveId != null) {
            requireOwnedHive(hiveId, userId);
            return jdbc.sql(baseSelect() + " WHERE d.hive_id = :hiveId AND a.created_by = :uid ORDER BY d.created_at DESC")
                    .param("hiveId", hiveId).param("uid", userId).query(MAPPER).list();
        }
        return jdbc.sql(baseSelect() + " WHERE a.created_by = :uid ORDER BY d.created_at DESC")
                .param("uid", userId).query(MAPPER).list();
    }

    public Device get(UUID id, UUID userId) {
        return jdbc.sql(baseSelect() + " WHERE d.id = :id AND a.created_by = :uid")
                .param("id", id).param("uid", userId)
                .query(MAPPER).list().stream().findFirst()
                .orElseThrow(() -> notFound("Device not found"));
    }

    @Transactional
    public Device create(CreateRequest req, UUID userId) {
        requireOwnedHive(req.hiveId(), userId);
        String status = normalizeStatus(req.status(), "inactive");
        UUID id;
        try {
            id = jdbc.sql("""
                    INSERT INTO public.devices (device_code, hive_id, device_name, status)
                    VALUES (:code, :hiveId, :name, :status)
                    RETURNING id
                    """)
                    .param("code", req.deviceCode().trim())
                    .param("hiveId", req.hiveId())
                    .param("name", blankToNull(req.deviceName()))
                    .param("status", status)
                    .query(UUID.class).single();
        } catch (DuplicateKeyException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Device code already exists");
        }
        cache.bump(userId.toString());
        return get(id, userId);
    }

    @Transactional
    public Device update(UUID id, UpdateRequest req, UUID userId) {
        Device existing = get(id, userId);
        String name = req.deviceName() == null ? existing.deviceName() : blankToNull(req.deviceName());
        String status = req.status() == null ? existing.status() : normalizeStatus(req.status(), existing.status());
        jdbc.sql("""
                UPDATE public.devices
                SET device_name = :name, status = :status, updated_at = now()
                WHERE id = :id
                """)
                .param("id", id).param("name", name).param("status", status)
                .update();
        cache.bump(userId.toString());
        return get(id, userId);
    }

    private void requireOwnedHive(UUID hiveId, UUID userId) {
        jdbc.sql("""
                SELECT h.id
                FROM public.hives h
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE h.id = :hiveId AND a.created_by = :uid
                """)
                .param("hiveId", hiveId).param("uid", userId)
                .query(UUID.class).optional()
                .orElseThrow(() -> notFound("Hive not found"));
    }

    private static String baseSelect() {
        return """
                SELECT d.id, d.device_code, d.hive_id, h.name AS hive_name, d.device_name,
                       d.status, d.last_seen_at, d.created_at, d.updated_at
                FROM public.devices d
                JOIN public.hives h ON h.id = d.hive_id
                JOIN public.apiaries a ON a.id = h.apiary_id
                """;
    }

    private static String normalizeStatus(String status, String fallback) {
        String value = status == null || status.isBlank() ? fallback : status.trim().toLowerCase();
        if (!ALLOWED_STATUSES.contains(value)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid device status");
        }
        return value;
    }



    private static String blankToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static UUID uuid(String value) { return value == null ? null : UUID.fromString(value); }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}


