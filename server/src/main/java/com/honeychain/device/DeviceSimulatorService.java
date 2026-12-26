package com.honeychain.device;

import com.honeychain.common.DeviceAuthService;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Local-development helper for the in-dashboard ESP32 simulator.
 *
 * <p>Seeds a factory device into {@code device_factory_registry} so the simulator can run the
 * real bootstrap / PIN / claim / ingest flow without manual SQL or Postman. Raw secrets are
 * returned once to the caller and only their hashes are stored. Disabled unless
 * {@code honeychain.device-simulator.enabled=true} (local {@code run-local.ps1} only).
 */
@Service
@ConditionalOnProperty(name = "honeychain.device-simulator.enabled", havingValue = "true")
public class DeviceSimulatorService {

    public record FactoryDevice(
            String deviceUid,
            String activationSecret,
            String physicalPin,
            String model,
            String status,
            String message
    ) {}

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int MAX_UID_ATTEMPTS = 5;

    private final JdbcClient jdbc;

    public DeviceSimulatorService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public FactoryDevice seedFactoryDevice(String requestedModel) {
        String model = (requestedModel == null || requestedModel.isBlank())
                ? "ESP32"
                : requestedModel.trim();
        if (model.length() > 60) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Model must be 60 characters or fewer");
        }

        for (int attempt = 0; attempt < MAX_UID_ATTEMPTS; attempt++) {
            String uid = generateUid();
            String secret = generateFactorySecret();
            String pin = String.format("%06d", RANDOM.nextInt(1_000_000));

            int inserted = jdbc.sql("""
                    INSERT INTO public.device_factory_registry
                        (device_uid, activation_secret_hash, physical_pin_hash, model, hardware_revision, status)
                    VALUES (:uid, :secretHash, :pinHash, :model, 'simulator', 'factory_new')
                    ON CONFLICT (device_uid) DO NOTHING
                    """)
                    .param("uid", uid)
                    .param("secretHash", DeviceAuthService.sha256Hex(secret))
                    .param("pinHash", DeviceAuthService.hashPin(pin))
                    .param("model", model)
                    .update();
            if (inserted == 1) {
                return new FactoryDevice(uid, secret, pin, model, "factory_new",
                        "Simulated factory device created. Run Bootstrap next, then verify the PIN on the Hives page.");
            }
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Could not allocate a unique simulation device UID. Please try again.");
    }

    private static String generateUid() {
        byte[] bytes = new byte[4];
        RANDOM.nextBytes(bytes);
        return "HC-SIM-" + HexFormat.of().withUpperCase().formatHex(bytes);
    }

    private static String generateFactorySecret() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
