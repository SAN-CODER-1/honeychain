package com.honeychain.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.honeychain.common.DeviceAuthService;
import com.honeychain.common.DeviceAuthService.Device;
import com.honeychain.device.DeviceProvisioningDtos.BootstrapRequest;
import com.honeychain.device.DeviceProvisioningDtos.BootstrapResponse;
import com.honeychain.device.DeviceProvisioningDtos.ClaimRequest;
import com.honeychain.device.DeviceProvisioningDtos.ClaimResponse;
import com.honeychain.device.DeviceProvisioningDtos.StatusResponse;
import com.honeychain.device.DeviceProvisioningDtos.VerifyPinRequest;
import com.honeychain.device.DeviceProvisioningDtos.VerifyPinResponse;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Real-database proof of the provisioning SQL. The whole test is transactional
 * and rolls back, so no factory registry row, device, session, or credential
 * persists after the run.
 */
@SpringBootTest
@Tag("integration")
@Transactional
class DeviceProvisioningIntegrationTest {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private DeviceProvisioningService service;

    @Autowired
    private DeviceAuthService deviceAuth;

    @Test
    void fullFlowAgainstRealDatabase() {
        Map<String, Object> ownedHive = jdbc.sql("""
                SELECT a.created_by AS owner_id, h.id AS hive_id
                FROM public.hives h
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE a.created_by IS NOT NULL
                ORDER BY h.id
                LIMIT 1
                """)
                .query().listOfRows().stream().findFirst().orElse(null);
        assumeTrue(ownedHive != null, "No owned hive available for integration test");

        UUID ownerId = (UUID) ownedHive.get("owner_id");
        UUID hiveId = (UUID) ownedHive.get("hive_id");
        String uid = "HC-IT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String factorySecret = "integration-factory-secret-" + UUID.randomUUID();
        String physicalPin = "638291";

        jdbc.sql("""
                INSERT INTO public.device_factory_registry
                    (device_uid, activation_secret_hash, physical_pin_hash, model)
                VALUES (:uid, :hash, :pin_hash, 'ESP32')
                """)
                .param("uid", uid)
                .param("hash", DeviceAuthService.sha256Hex(factorySecret))
                .param("pin_hash", DeviceAuthService.hashPin(physicalPin))
                .update();

        // 1. Factory-backed bootstrap creates a setup token but no temporary activation code.
        BootstrapResponse boot = service.bootstrap(
                new BootstrapRequest(uid, factorySecret, "ESP32", "1.0.0"));
        assertThat(boot.status()).isEqualTo("discovered");
        assertThat(boot.setupToken()).isNotBlank();
        assertThat(service.discovered().devices())
                .anySatisfy(device -> assertThat(device.displayLabel()).isEqualTo(uid));

        // 2. Farmer verifies the printed physical PIN, then assigns an owned hive.
        VerifyPinResponse verified = service.verifyPin(
                new VerifyPinRequest(uid, physicalPin), ownerId);
        assertThat(verified.status()).isEqualTo("pin_verified");
        ClaimResponse claim = service.claim(
                new ClaimRequest(uid, hiveId, "Integration sensor"), ownerId);
        assertThat(claim.status()).isEqualTo("assigned");
        Long devices = jdbc.sql("SELECT count(*) FROM public.devices WHERE device_code = :uid")
                .param("uid", uid).query(Long.class).single();
        assertThat(devices).isEqualTo(1L);

        // 3. Device poll receives a usable token exactly once.
        StatusResponse provisioned = service.status(boot.setupToken(), uid);
        assertThat(provisioned.status()).isEqualTo("provisioned");
        assertThat(provisioned.deviceToken()).isNotBlank();
        Device device = deviceAuth.authenticate(uid, provisioned.deviceToken());
        assertThat(device.hiveId()).isEqualTo(hiveId);
        assertThatThrownBy(() -> service.status(boot.setupToken(), uid))
                .isInstanceOf(ResponseStatusException.class);

        // 4. First reading activation is reflected in the real devices row.
        service.activateOnFirstReading(device.id());
        String provisioningStatus = jdbc.sql(
                        "SELECT provisioning_status FROM public.devices WHERE id = :id")
                .param("id", device.id()).query(String.class).single();
        assertThat(provisioningStatus).isEqualTo("active");

        // 5. Rotation is queued, exchanged once, and revocation ends access.
        service.rotate(device.id(), ownerId);
        var exchanged = service.exchange(uid, provisioned.deviceToken());
        assertThat(exchanged.deviceToken()).isNotBlank();
        assertThatThrownBy(() -> deviceAuth.authenticate(uid, provisioned.deviceToken()))
                .isInstanceOf(ResponseStatusException.class);

        service.revoke(device.id(), ownerId);
        assertThatThrownBy(() -> deviceAuth.authenticate(uid, exchanged.deviceToken()))
                .isInstanceOf(ResponseStatusException.class);
    }
}
