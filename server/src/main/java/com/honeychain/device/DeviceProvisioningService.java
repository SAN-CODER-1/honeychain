package com.honeychain.device;

import com.honeychain.common.DeviceAuthService;
import com.honeychain.device.DeviceEventService;
import com.honeychain.device.DeviceProvisioningDtos.BootstrapRequest;
import com.honeychain.device.DeviceProvisioningDtos.BootstrapResponse;
import com.honeychain.device.DeviceProvisioningDtos.ClaimRequest;
import com.honeychain.device.DeviceProvisioningDtos.ClaimResponse;
import com.honeychain.device.DeviceProvisioningDtos.CredentialExchangeResponse;
import com.honeychain.device.DeviceProvisioningDtos.DiscoveredDevice;
import com.honeychain.device.DeviceProvisioningDtos.DiscoveredResponse;
import com.honeychain.device.DeviceProvisioningDtos.RevokeResponse;
import com.honeychain.device.DeviceProvisioningDtos.RotateResponse;
import com.honeychain.device.DeviceProvisioningDtos.StatusResponse;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.honeychain.cache.CacheService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * ESP32 connection and provisioning workflow.
 *
 * Factory registry is the only trust anchor. A device proves possession of its
 * one-time factory activation secret to bootstrap; a farmer then proves hive
 * ownership with a Supabase JWT and enters the single-use activation code shown
 * by the device. Only after that claim is a device token generated, and it is
 * returned exactly once over the device's authenticated status poll.
 *
 * No raw secret, activation code, setup token, or device token is persisted.
 */
@Service
@Transactional(readOnly = true)
public class DeviceProvisioningService {

    private static final int ACTIVATION_CODE_DIGITS = 6;
    private static final int MAX_CODE_ATTEMPTS = 5;

    private final JdbcClient jdbc;
    private final DeviceAuthService deviceAuth;
    private final DeviceEventService events;
    private final CacheService cache;

    public DeviceProvisioningService(JdbcClient jdbc, DeviceAuthService deviceAuth, DeviceEventService events) {
        this(jdbc, deviceAuth, events, CacheService.disabled());
    }

    @Autowired
    public DeviceProvisioningService(JdbcClient jdbc, DeviceAuthService deviceAuth, DeviceEventService events,
                                     CacheService cache) {
        this.jdbc = jdbc;
        this.deviceAuth = deviceAuth;
        this.events = events;
        this.cache = cache;
    }

    @Transactional
    public BootstrapResponse bootstrap(BootstrapRequest request) {
        String uid = normalizeUid(request.deviceUid());
        if (uid == null) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid device identity");
        }

        Map<String, Object> registry = jdbc.sql("""
                SELECT device_uid, activation_secret_hash, model, status, registered_device_id
                FROM public.device_factory_registry
                WHERE device_uid = :uid
                """)
                .param("uid", uid)
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> error(HttpStatus.UNAUTHORIZED, "Invalid device identity"));

        String storedSecretHash = (String) registry.get("activation_secret_hash");
        if (storedSecretHash == null || request.activationSecret() == null
                || !DeviceAuthService.secureEquals(
                        DeviceAuthService.sha256Hex(request.activationSecret()), storedSecretHash)) {
            throw error(HttpStatus.UNAUTHORIZED, "Invalid device identity");
        }

        String registryStatus = (String) registry.get("status");
        if ("revoked".equals(registryStatus) || "retired".equals(registryStatus)) {
            throw error(HttpStatus.FORBIDDEN, "Device is no longer eligible for provisioning");
        }
        // Recovery path: factory identity is valid, but the ESP32 may have lost its one-time
        // device token before first successful communication (common after reflashing/NVS erase).
        // We only recover when there is no evidence the device ever communicated successfully.
        boolean recoverable = registry.get("registered_device_id") != null
                && List.of("assigned", "provisioned").contains(registryStatus)
                && canRecoverLostToken(uid);
        if (recoverable) {
            recoverLostTokenProvisioning(uid);
        } else if (registry.get("registered_device_id") != null
                || List.of("assigned", "provisioned", "active").contains(registryStatus)) {
            throw error(HttpStatus.CONFLICT,
                    "Device has already been connected. Remove the sensor from the hive dashboard before re-provisioning.");
        }

        expireStaleSessions();

        Integer openSession = jdbc.sql("""
                SELECT 1 FROM public.device_claim_sessions
                WHERE device_uid = :uid
                  AND status IN ('discovered', 'claimed', 'assigned', 'provisioned')
                LIMIT 1
                """)
                .param("uid", uid)
                .query(Integer.class).optional().orElse(null);
        if (openSession != null) {
            throw error(HttpStatus.CONFLICT, "Device is already waiting to be connected");
        }

        String activationCode = DeviceAuthService.generateNumericCode(ACTIVATION_CODE_DIGITS);
        String setupToken = DeviceAuthService.generateToken();
        String model = registry.get("model") == null ? "ESP32" : (String) registry.get("model");

        // The database owns time. Its clock can differ from the JVM clock, and
        // discovered_at defaults to SQL now(), so expiry must also come from SQL.
        Instant expiresAt;
        try {
            Map<String, Object> inserted = jdbc.sql("""
                    INSERT INTO public.device_claim_sessions
                        (device_uid, status, activation_code_hash, setup_token_hash, expires_at)
                    VALUES (:uid, 'discovered', :code_hash, :setup_hash,
                            now() + interval '10 minutes')
                    RETURNING expires_at
                    """)
                    .param("uid", uid)
                    .param("code_hash", DeviceAuthService.sha256Hex(activationCode))
                    .param("setup_hash", DeviceAuthService.sha256Hex(setupToken))
                    .query().singleRow();
            expiresAt = instant(inserted.get("expires_at"));
        } catch (DuplicateKeyException e) {
            throw error(HttpStatus.CONFLICT, "Device is already waiting to be connected");
        }

        jdbc.sql("""
                UPDATE public.device_factory_registry
                SET status = 'discovered', updated_at = now()
                WHERE device_uid = :uid AND status IN ('factory_new', 'assigned', 'provisioned')
                """)
                .param("uid", uid)
                .update();

        return new BootstrapResponse(
                "discovered", uid, model, activationCode, setupToken, expiresAt);
    }

    @Transactional
    public DiscoveredResponse discovered() {
        expireStaleSessions();
        List<DiscoveredDevice> devices = jdbc.sql("""
                SELECT s.device_uid, r.model, s.status, s.discovered_at, s.expires_at
                FROM public.device_claim_sessions s
                JOIN public.device_factory_registry r ON r.device_uid = s.device_uid
                WHERE s.status = 'discovered' AND s.expires_at > now()
                ORDER BY s.discovered_at DESC, s.device_uid
                """)
                .query((rs, rowNum) -> new DiscoveredDevice(
                        rs.getString("device_uid"),
                        rs.getString("model"),
                        "Ready",
                        instant(rs.getObject("discovered_at", OffsetDateTime.class)),
                        instant(rs.getObject("expires_at", OffsetDateTime.class))))
                .list();
        return new DiscoveredResponse(devices);
    }

    @Transactional
    public ClaimResponse claim(ClaimRequest request, UUID userId) {
        expireStaleSessions();
        String uid = normalizeUid(request.displayLabel());
        if (uid == null) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid device identity");
        }
        String code = request.activationCode() == null ? "" : request.activationCode().trim();

        Map<String, Object> session = jdbc.sql("""
                SELECT s.id, s.device_uid, s.activation_code_hash, s.code_attempts,
                       r.status AS registry_status, r.model
                FROM public.device_claim_sessions s
                JOIN public.device_factory_registry r ON r.device_uid = s.device_uid
                WHERE s.device_uid = :uid
                  AND s.status = 'discovered'
                  AND s.expires_at > now()
                FOR UPDATE OF s
                """)
                .param("uid", uid)
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> error(HttpStatus.BAD_REQUEST, "Invalid or expired activation code"));

        if (!DeviceAuthService.secureEquals(
                DeviceAuthService.sha256Hex(code), (String) session.get("activation_code_hash"))) {
            int attempts = ((Number) session.get("code_attempts")).intValue() + 1;
            jdbc.sql("""
                    UPDATE public.device_claim_sessions
                    SET code_attempts = LEAST(code_attempts + 1, 10),
                        status = CASE WHEN code_attempts + 1 >= :max THEN 'failed' ELSE status END
                    WHERE id = :id
                    """)
                    .param("id", session.get("id"))
                    .param("max", MAX_CODE_ATTEMPTS)
                    .update();
            if (attempts >= MAX_CODE_ATTEMPTS) {
                throw error(HttpStatus.TOO_MANY_REQUESTS, "Too many activation attempts");
            }
            throw error(HttpStatus.BAD_REQUEST, "Invalid or expired activation code");
        }

        String registryStatus = (String) session.get("registry_status");
        if (List.of("assigned", "provisioned", "active", "revoked", "retired").contains(registryStatus)) {
            throw error(HttpStatus.CONFLICT, "Device has already been connected");
        }

        String hiveName = requireOwnedHive(request.hiveId(), userId);

        UUID deviceId;
        // Reuse existing device row only for a controlled lost-token recovery case:
        // same UID, no successful communication, and not active/revoked.
        UUID existingDeviceId = jdbc.sql("""
                SELECT d.id
                FROM public.devices d
                JOIN public.device_factory_registry r ON r.registered_device_id = d.id
                WHERE d.device_code = :code
                  AND r.device_uid = :code
                  AND d.provisioning_status IN ('assigned', 'provisioned')
                  AND d.last_seen_at IS NULL
                  AND d.activated_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM public.sensor_readings sr WHERE sr.device_id = d.id)
                  AND NOT EXISTS (SELECT 1 FROM public.device_health dh WHERE dh.device_id = d.id)
                """)
                .param("code", uid)
                .query(UUID.class)
                .optional()
                .orElse(null);

        if (existingDeviceId != null) {
            deviceId = existingDeviceId;
            jdbc.sql("""
                    UPDATE public.devices
                    SET hive_id = :hive, device_name = :name, status = 'inactive',
                        provisioning_status = 'assigned', claimed_by = :uid, claimed_at = now(),
                        device_token_hash = NULL, pending_rotation = false, token_revoked_at = now(),
                        updated_at = now()
                    WHERE id = :id
                    """)
                    .param("hive", request.hiveId())
                    .param("name", clean(request.deviceName()))
                    .param("uid", userId)
                    .param("id", deviceId)
                    .update();
        } else {
            try {
                deviceId = jdbc.sql("""
                        INSERT INTO public.devices
                            (device_code, hive_id, device_name, status, provisioning_status,
                             claimed_by, claimed_at)
                        VALUES (:code, :hive, :name, 'inactive', 'assigned', :uid, now())
                        RETURNING id
                        """)
                        .param("code", uid)
                        .param("hive", request.hiveId())
                        .param("name", clean(request.deviceName()))
                        .param("uid", userId)
                        .query(UUID.class).single();
            } catch (DuplicateKeyException e) {
                throw error(HttpStatus.CONFLICT, "Device has already been connected. Remove it from the dashboard before re-provisioning.");
            }
        }

        jdbc.sql("""
                UPDATE public.device_claim_sessions
                SET status = 'assigned', hive_id = :hive, device_id = :device,
                    claimed_by = :uid, claimed_at = now(),
                    expires_at = now() + interval '24 hours'
                WHERE id = :id AND status = 'discovered'
                """)
                .param("hive", request.hiveId())
                .param("device", deviceId)
                .param("uid", userId)
                .param("id", session.get("id"))
                .update();

        jdbc.sql("""
                UPDATE public.device_factory_registry
                SET status = 'assigned', registered_device_id = :device, registered_at = now()
                WHERE device_uid = :uid AND status IN ('factory_new', 'discovered')
                """)
                .param("device", deviceId)
                .param("uid", uid)
                .update();

        cache.bump(userId.toString());
        return new ClaimResponse(
                "assigned", uid, hiveName, "Sensor connected. Waiting for its first reading.");
    }

    @Transactional
    public StatusResponse status(String setupToken, String deviceUid) {
        if (setupToken == null || setupToken.isBlank()) {
            throw error(HttpStatus.UNAUTHORIZED, "Missing setup token");
        }
        String uid = normalizeUid(deviceUid);
        if (uid == null) {
            throw error(HttpStatus.BAD_REQUEST, "Invalid device identity");
        }

        Map<String, Object> session = jdbc.sql("""
                SELECT s.*, d.id AS linked_device_id, d.provisioning_status,
                       (s.expires_at <= now()) AS session_expired
                FROM public.device_claim_sessions s
                LEFT JOIN public.devices d ON d.id = s.device_id
                WHERE s.device_uid = :uid
                FOR UPDATE OF s
                """)
                .param("uid", uid)
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> error(HttpStatus.UNAUTHORIZED, "Invalid setup token"));

        String setupHash = (String) session.get("setup_token_hash");
        if (setupHash == null || !DeviceAuthService.secureEquals(
                DeviceAuthService.sha256Hex(setupToken), setupHash)) {
            throw error(HttpStatus.UNAUTHORIZED, "Invalid setup token");
        }

        String status = (String) session.get("status");
        if ("discovered".equals(status)) {
            if (Boolean.TRUE.equals(session.get("session_expired"))) {
                jdbc.sql("UPDATE public.device_claim_sessions SET status = 'expired' WHERE id = :id")
                        .param("id", session.get("id")).update();
                return new StatusResponse("expired", uid, null,
                        instant(session.get("expires_at")), "Activation code expired. Restart the sensor setup.");
            }
            return new StatusResponse("discovered", uid, null,
                    instant(session.get("expires_at")), "Waiting for the farmer to connect this sensor.");
        }
        if ("revoked".equals(status) || "failed".equals(status)) {
            throw error(HttpStatus.FORBIDDEN, "Device provisioning is no longer available");
        }
        if ("expired".equals(status)) {
            return new StatusResponse("expired", uid, null,
                    instant(session.get("expires_at")), "Activation code expired. Restart the sensor setup.");
        }
        if ("active".equals(status)) {
            return new StatusResponse("active", uid, null, null, "Sensor is active.");
        }
        if (!"assigned".equals(status)) {
            return new StatusResponse(status, uid, null, null, "Waiting for assignment.");
        }
        if (Boolean.TRUE.equals(session.get("session_expired"))) {
            jdbc.sql("UPDATE public.device_claim_sessions SET status = 'expired' WHERE id = :id")
                    .param("id", session.get("id")).update();
            return new StatusResponse("expired", uid, null,
                    instant(session.get("expires_at")), "Setup window expired. Restart the sensor setup.");
        }

        UUID deviceId = uuid(session.get("linked_device_id"));
        if (deviceId == null) {
            throw error(HttpStatus.UNPROCESSABLE_ENTITY, "Sensor assignment is incomplete");
        }
        if (!"assigned".equals(session.get("provisioning_status"))) {
            throw error(HttpStatus.CONFLICT, "Sensor credential is already provisioned");
        }

        String token = DeviceAuthService.generateToken();
        String tokenHash = DeviceAuthService.sha256Hex(token);

        jdbc.sql("""
                UPDATE public.device_credentials
                SET status = 'revoked', revoked_at = now()
                WHERE device_id = :id AND status = 'active'
                """)
                .param("id", deviceId)
                .update();

        jdbc.sql("""
                INSERT INTO public.device_credentials (device_id, session_id, token_hash, status, activated_at)
                VALUES (:device, :session, :hash, 'active', now())
                """)
                .param("device", deviceId)
                .param("session", session.get("id"))
                .param("hash", tokenHash)
                .update();

        int updated = jdbc.sql("""
                UPDATE public.devices
                SET device_token_hash = :hash, provisioning_status = 'provisioned', updated_at = now()
                WHERE id = :id AND provisioning_status = 'assigned' AND pending_rotation = false
                """)
                .param("hash", tokenHash)
                .param("id", deviceId)
                .update();
        if (updated != 1) {
            throw error(HttpStatus.CONFLICT, "Sensor credential is already provisioned");
        }

        jdbc.sql("""
                UPDATE public.device_claim_sessions
                SET status = 'provisioned', setup_token_hash = NULL, token_delivered_at = now()
                WHERE id = :id AND status = 'assigned'
                """)
                .param("id", session.get("id"))
                .update();
        jdbc.sql("""
                UPDATE public.device_factory_registry
                SET status = 'provisioned', updated_at = now()
                WHERE device_uid = :uid
                """)
                .param("uid", uid)
                .update();

        if (session.get("claimed_by") != null) {
            cache.bump(session.get("claimed_by").toString());
        }
        return new StatusResponse("provisioned", uid, token, null,
                "Store this token securely. It will not be shown again.");
    }

    @Transactional
    public CredentialExchangeResponse exchange(String deviceUid, String token) {
        String uid = normalizeUid(deviceUid);
        if (uid == null) {
            throw error(HttpStatus.UNAUTHORIZED, "Invalid device");
        }
        DeviceAuthService.Device device = deviceAuth.authenticate(uid, token);

        Boolean pending = jdbc.sql("SELECT pending_rotation FROM public.devices WHERE id = :id")
                .param("id", device.id())
                .query(Boolean.class).single();
        if (!Boolean.TRUE.equals(pending)) {
            throw error(HttpStatus.BAD_REQUEST, "No credential rotation is pending");
        }

        String newToken = DeviceAuthService.generateToken();
        String newHash = DeviceAuthService.sha256Hex(newToken);

        jdbc.sql("""
                UPDATE public.device_credentials
                SET status = 'revoked', revoked_at = now()
                WHERE device_id = :id AND status = 'active'
                """)
                .param("id", device.id())
                .update();
        jdbc.sql("""
                INSERT INTO public.device_credentials (device_id, token_hash, status, activated_at)
                VALUES (:device, :hash, 'active', now())
                """)
                .param("device", device.id())
                .param("hash", newHash)
                .update();
        jdbc.sql("""
                UPDATE public.devices
                SET device_token_hash = :hash, pending_rotation = false,
                    token_rotated_at = now(), updated_at = now()
                WHERE id = :id
                """)
                .param("hash", newHash)
                .param("id", device.id())
                .update();

        return new CredentialExchangeResponse("rotated", newToken);
    }

    @Transactional
    public RotateResponse rotate(UUID deviceId, UUID userId) {
        Map<String, Object> device = requireOwnedDevice(deviceId, userId);
        if ("revoked".equals(device.get("provisioning_status"))) {
            throw error(HttpStatus.FORBIDDEN, "Device is revoked");
        }
        jdbc.sql("""
                UPDATE public.devices
                SET pending_rotation = true, updated_at = now()
                WHERE id = :id
                """)
                .param("id", deviceId)
                .update();
        return new RotateResponse("pending",
                "A new credential will be delivered to the sensor on its next secure poll.");
    }

    @Transactional
    public RevokeResponse revoke(UUID deviceId, UUID userId) {
        requireOwnedDevice(deviceId, userId);
        revokeOwnedDevice(deviceId);
        cache.bump(userId.toString());
        return new RevokeResponse("revoked", "Sensor access has been revoked.");
    }

    /**
     * Revokes credentials and deletes the device record so the same physical sensor UID can be
     * bootstrapped again (operator must still know the factory secret). No secrets are returned.
     */
    @Transactional
    public void removeDevice(UUID deviceId, UUID userId) {
        requireOwnedDevice(deviceId, userId);
        revokeOwnedDevice(deviceId);
        jdbc.sql("""
                UPDATE public.device_factory_registry
                SET status = 'factory_new',
                    registered_device_id = NULL,
                    registered_at = NULL,
                    updated_at = now()
                WHERE registered_device_id = :id
                """).param("id", deviceId).update();
        jdbc.sql("DELETE FROM public.device_claim_sessions WHERE device_id = :id")
                .param("id", deviceId).update();
        jdbc.sql("DELETE FROM public.devices WHERE id = :id")
                .param("id", deviceId).update();
        events.record(deviceId, null, null, "DEVICE_REMOVED", "dashboard", "warning",
                "Device was removed from dashboard and credentials revoked.", java.util.Map.of("device_id", deviceId.toString()));
        cache.bump(userId.toString());
    }

    private void revokeOwnedDevice(UUID deviceId) {
        jdbc.sql("""
                UPDATE public.devices
                SET device_token_hash = NULL, provisioning_status = 'revoked', status = 'offline',
                    pending_rotation = false, token_revoked_at = now(), updated_at = now()
                WHERE id = :id
                """)
                .param("id", deviceId)
                .update();
        jdbc.sql("""
                UPDATE public.device_credentials
                SET status = 'revoked', revoked_at = now()
                WHERE device_id = :id AND status IN ('active', 'pending')
                """)
                .param("id", deviceId)
                .update();
        jdbc.sql("""
                UPDATE public.device_claim_sessions
                SET status = 'revoked'
                WHERE device_id = :id AND status NOT IN ('expired', 'failed')
                """)
                .param("id", deviceId)
                .update();
        jdbc.sql("""
                UPDATE public.device_factory_registry
                SET status = 'revoked', updated_at = now()
                WHERE registered_device_id = :id
                """)
                .param("id", deviceId)
                .update();
    }

    /** Called only after a telemetry reading has been inserted and authenticated. */
    @Transactional
    public void activateOnFirstReading(UUID deviceId) {
        int updated = jdbc.sql("""
                UPDATE public.devices
                SET provisioning_status = 'active', activated_at = COALESCE(activated_at, now()),
                    updated_at = now()
                WHERE id = :id AND provisioning_status IN ('assigned', 'provisioned')
                """)
                .param("id", deviceId)
                .update();
        if (updated == 0) {
            return;
        }
        jdbc.sql("""
                UPDATE public.device_claim_sessions
                SET status = 'active', activated_at = COALESCE(activated_at, now())
                WHERE device_id = :id AND status IN ('assigned', 'provisioned')
                """)
                .param("id", deviceId)
                .update();
        jdbc.sql("""
                UPDATE public.device_factory_registry
                SET status = 'active', updated_at = now()
                WHERE registered_device_id = :id AND status <> 'revoked'
                """)
                .param("id", deviceId)
                .update();
    }

    /**
     * Recovery is allowed only for a claimed/provisioned device that never successfully
     * communicated (no last_seen_at, no telemetry, no health). This covers the common case
     * where the ESP32 lost NVS before persisting the one-time device token.
     */
    private boolean canRecoverLostToken(String deviceUid) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1
                    FROM public.devices d
                    JOIN public.device_factory_registry r ON r.registered_device_id = d.id
                    WHERE r.device_uid = :uid
                      AND r.status IN ('assigned', 'provisioned')
                      AND d.provisioning_status IN ('assigned', 'provisioned')
                      AND d.last_seen_at IS NULL
                      AND d.activated_at IS NULL
                      AND NOT EXISTS (SELECT 1 FROM public.sensor_readings sr WHERE sr.device_id = d.id)
                      AND NOT EXISTS (SELECT 1 FROM public.device_health dh WHERE dh.device_id = d.id)
                )
                """)
                .param("uid", deviceUid)
                .query(Boolean.class)
                .single();
    }

    /**
     * Revokes any issued-but-lost credentials and moves the device back to a discoverable
     * state without deleting telemetry/history. The existing device row remains linked to
     * its hive; claim will update assignment state. Raw tokens are never returned.
     */
    private void recoverLostTokenProvisioning(String deviceUid) {
        UUID deviceId = jdbc.sql("""
                SELECT registered_device_id
                FROM public.device_factory_registry
                WHERE device_uid = :uid
                """)
                .param("uid", deviceUid)
                .query(UUID.class)
                .optional()
                .orElse(null);
        if (deviceId == null) return;

        jdbc.sql("""
                UPDATE public.devices
                SET device_token_hash = NULL,
                    provisioning_status = 'assigned',
                    status = 'inactive',
                    pending_rotation = false,
                    token_revoked_at = now(),
                    updated_at = now()
                WHERE id = :id
                  AND provisioning_status IN ('assigned', 'provisioned')
                  AND last_seen_at IS NULL
                """)
                .param("id", deviceId)
                .update();

        jdbc.sql("""
                UPDATE public.device_credentials
                SET status = 'revoked', revoked_at = now()
                WHERE device_id = :id AND status IN ('active', 'pending')
                """)
                .param("id", deviceId)
                .update();

        jdbc.sql("""
                UPDATE public.device_claim_sessions
                SET status = 'expired', setup_token_hash = NULL, updated_at = now()
                WHERE device_uid = :uid
                  AND status IN ('discovered', 'claimed', 'assigned', 'provisioned')
                """)
                .param("uid", deviceUid)
                .update();

        jdbc.sql("""
                UPDATE public.device_factory_registry
                SET status = 'factory_new', updated_at = now()
                WHERE device_uid = :uid AND status IN ('assigned', 'provisioned', 'discovered')
                """)
                .param("uid", deviceUid)
                .update();
    }

    private void expireStaleSessions() {
        jdbc.sql("""
                UPDATE public.device_claim_sessions
                SET status = 'expired'
                WHERE status IN ('discovered', 'assigned') AND expires_at <= now()
                """)
                .update();
    }

    private String requireOwnedHive(UUID hiveId, UUID userId) {
        return jdbc.sql("""
                SELECT h.name
                FROM public.hives h
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE h.id = :hive AND a.created_by = :uid
                """)
                .param("hive", hiveId)
                .param("uid", userId)
                .query(String.class).optional()
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Hive not found"));
    }

    private Map<String, Object> requireOwnedDevice(UUID deviceId, UUID userId) {
        return jdbc.sql("""
                SELECT d.id, d.provisioning_status, d.device_code
                FROM public.devices d
                JOIN public.hives h ON h.id = d.hive_id
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE d.id = :id AND a.created_by = :uid
                """)
                .param("id", deviceId)
                .param("uid", userId)
                .query().listOfRows().stream().findFirst()
                .orElseThrow(() -> error(HttpStatus.NOT_FOUND, "Device not found"));
    }

    private static String normalizeUid(String value) {
        if (value == null) return null;
        String trimmed = value.trim().toUpperCase();
        return trimmed.matches("^[A-Z0-9][A-Z0-9-]{2,39}$") ? trimmed : null;
    }

    private static String clean(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant i) return i;
        if (value instanceof OffsetDateTime o) return o.toInstant();
        if (value instanceof Timestamp t) return t.toInstant();
        return Instant.parse(value.toString());
    }

    private static UUID uuid(Object value) {
        if (value == null) return null;
        if (value instanceof UUID id) return id;
        return UUID.fromString(value.toString());
    }

    private static ResponseStatusException error(HttpStatus status, String message) {
        return new ResponseStatusException(status, message);
    }
}

