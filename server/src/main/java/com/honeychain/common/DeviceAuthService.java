package com.honeychain.common;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Resolves device_code -> device_id/hive_id and verifies the secret token.
 * devices.device_token_hash stores only the lowercase hex SHA-256 of the token.
 */
@Service
public class DeviceAuthService {

    public record Device(UUID id, UUID hiveId, String provisioningStatus) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final PasswordEncoder PIN_ENCODER = new BCryptPasswordEncoder(10);

    private final JdbcClient jdbc;

    public DeviceAuthService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Device authenticate(String deviceCode, String token) {
        if (token == null || token.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing device token");
        }
        var row = jdbc.sql("""
                SELECT id, hive_id, device_token_hash, provisioning_status
                FROM public.devices
                WHERE device_code = :c AND provisioning_status <> 'revoked'
                """)
                .param("c", deviceCode)
                .query()
                .listOfRows()
                .stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid device"));

        String stored = (String) row.get("device_token_hash");
        if (stored == null || !secureEquals(sha256Hex(token), stored)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid device");
        }
        return new Device(
                (UUID) row.get("id"),
                (UUID) row.get("hive_id"),
                (String) row.get("provisioning_status"));
    }

    /** 32 random bytes, URL-safe. Returned to the device exactly once; never stored in plaintext. */
    public static String generateToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * Hashes a factory-printed 6-digit physical PIN with bcrypt. A plain SHA-256 hash is
     * unsuitable for a low-entropy PIN because the whole keyspace can be enumerated offline.
     */
    public static String hashPin(String pin) {
        if (pin == null || !pin.matches("^\\d{6}$")) {
            throw new IllegalArgumentException("PIN must be exactly 6 digits");
        }
        return PIN_ENCODER.encode(pin);
    }

    /** Verifies a physical PIN against its stored bcrypt hash in constant time. */
    public static boolean verifyPin(String pin, String storedHash) {
        if (pin == null || storedHash == null || !pin.matches("^\\d{6}$")) {
            return false;
        }
        try {
            return PIN_ENCODER.matches(pin, storedHash);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    /** Constant-time comparison of two lowercase hex hashes. */
    public static boolean secureEquals(String left, String right) {
        if (left == null || right == null) {
            return false;
        }
        return MessageDigest.isEqual(
                left.toLowerCase().getBytes(StandardCharsets.UTF_8),
                right.toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256Hex(String s) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
