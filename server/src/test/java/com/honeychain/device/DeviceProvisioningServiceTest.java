package com.honeychain.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.honeychain.common.DeviceAuthService;
import com.honeychain.device.DeviceProvisioningDtos.BootstrapRequest;
import com.honeychain.device.DeviceProvisioningDtos.BootstrapResponse;
import com.honeychain.device.DeviceProvisioningDtos.ClaimRequest;
import com.honeychain.device.DeviceProvisioningDtos.ClaimResponse;
import com.honeychain.device.DeviceProvisioningDtos.StatusResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DeviceProvisioningServiceTest {

    private static final String UID = "HC-002";
    private static final String FACTORY_SECRET = "factory-one-time-secret-123456";
    private static final String ACTIVATION_CODE = "482913";
    private static final String SETUP_TOKEN = "setup-token-abcdefghijklmnopqrstuvwxyz";
    private static final String OWNER = "11111111-1111-4111-8111-111111111111";
    private static final UUID HIVE_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID DEVICE_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID SESSION_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");

    @Mock
    private JdbcClient jdbc;

    @Mock
    private DeviceAuthService deviceAuth;

    @Mock
    private DeviceEventService events;

    private DeviceProvisioningService service;
    private final List<String> sqls = new ArrayList<>();
    private final Map<String, Object> params = new LinkedHashMap<>();
    private final List<Map<String, Object>> paramHistory = new ArrayList<>();

    private List<Map<String, Object>> registryRows = List.of();
    private List<Map<String, Object>> openSessionRows = List.of();
    private List<Map<String, Object>> claimRows = List.of();
    private List<Map<String, Object>> insertReturningRows = List.of();
    private List<String> hiveNames = List.of();
    private List<Map<String, Object>> statusRows = List.of();
    private List<Boolean> pendingFlags = List.of();
    private int pendingIndex = 0;
    private List<Map<String, Object>> ownedDeviceRows = List.of();
    private List<DeviceProvisioningDtos.DiscoveredDevice> discoveredRows = List.of();

    @BeforeEach
    void setUp() {
        service = new DeviceProvisioningService(jdbc, deviceAuth, events);
        insertReturningRows = List.of(Map.of("expires_at", Instant.parse("2030-01-01T00:00:00Z")));
        when(jdbc.sql(anyString())).thenAnswer(invocation -> fakeSpec(invocation.getArgument(0)));
    }

    @Test
    void bootstrapRejectsUnknownFactoryIdentity() {
        registryRows = List.of();

        assertThatThrownBy(() -> service.bootstrap(bootstrapRequest(FACTORY_SECRET)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.UNAUTHORIZED));

        assertThat(sqls).noneMatch(sql -> sql.contains("INSERT INTO public.device_claim_sessions"));
    }

    @Test
    void bootstrapRejectsWrongActivationSecret() {
        registryRows = List.of(registryRow(UID, DeviceAuthService.sha256Hex("a-different-secret-value-123")));

        assertThatThrownBy(() -> service.bootstrap(bootstrapRequest(FACTORY_SECRET)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void bootstrapCreatesOneTimeCodeAndSetupToken() {
        registryRows = List.of(registryRow(UID, DeviceAuthService.sha256Hex(FACTORY_SECRET)));
        openSessionRows = List.of();

        BootstrapResponse response = service.bootstrap(bootstrapRequest(FACTORY_SECRET));

        assertThat(response.status()).isEqualTo("discovered");
        assertThat(response.displayLabel()).isEqualTo(UID);
        assertThat(response.activationCode()).matches("^\\d{6}$");
        assertThat(response.setupToken()).isNotBlank();
        assertThat(params.get("code_hash")).isEqualTo(DeviceAuthService.sha256Hex(response.activationCode()));
        assertThat(params.get("setup_hash")).isEqualTo(DeviceAuthService.sha256Hex(response.setupToken()));
        assertThat(String.valueOf(params.get("setup_hash"))).isNotEqualTo(response.setupToken());
    }

    @Test
    void bootstrapUsesDatabaseClockForExpiry() {
        Instant databaseExpiry = Instant.parse("2030-01-01T00:00:00Z");
        registryRows = List.of(registryRow(UID, DeviceAuthService.sha256Hex(FACTORY_SECRET)));
        openSessionRows = List.of();
        insertReturningRows = List.of(Map.of("expires_at", databaseExpiry));

        BootstrapResponse response = service.bootstrap(bootstrapRequest(FACTORY_SECRET));

        assertThat(response.expiresAt()).isEqualTo(databaseExpiry);
        assertThat(sqls).anyMatch(sql -> sql.contains("RETURNING expires_at")
                && sql.contains("now() + interval '10 minutes'"));
        assertThat(params).doesNotContainKey("expires_at");
    }

    @Test
    void claimRejectsWrongCodeWithoutCreatingDevice() {
        claimRows = List.of(claimRow());

        assertThatThrownBy(() -> service.claim(claimRequest("000000"), ownerId()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(sqls).noneMatch(sql -> sql.contains("INSERT INTO public.devices"));
        assertThat(sqls).anyMatch(sql -> sql.contains("code_attempts + 1"));
    }

    @Test
    void claimRequiresOwnedHive() {
        claimRows = List.of(claimRow());
        hiveNames = List.of();

        assertThatThrownBy(() -> service.claim(claimRequest(ACTIVATION_CODE), ownerId()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> {
                    ResponseStatusException ex = (ResponseStatusException) error;
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(ex.getReason()).isEqualTo("Hive not found");
                });

        assertThat(sqls).noneMatch(sql -> sql.contains("INSERT INTO public.devices"));
    }

    @Test
    void claimCreatesExactlyOneDeviceAndLinksOwnedHive() {
        claimRows = List.of(claimRow());
        hiveNames = List.of("Hive A");

        ClaimResponse response = service.claim(claimRequest(ACTIVATION_CODE), ownerId());

        assertThat(response.status()).isEqualTo("assigned");
        assertThat(response.hiveName()).isEqualTo("Hive A");
        assertThat(sqls).anyMatch(sql -> sql.contains("INSERT INTO public.devices")
                && sql.contains("claimed_by") && sql.contains(":uid"));
        assertThat(sqls).anyMatch(sql -> sql.contains("status = 'assigned'")
                && sql.contains("claimed_by = :uid"));
        assertThat(paramHistory).anyMatch(p -> ownerId().equals(p.get("uid")));
    }

    @Test
    void statusDeliversTokenOnceAndRejectsReplay() {
        Map<String, Object> row = assignedStatusRow();
        statusRows = List.of(row);

        StatusResponse first = service.status(SETUP_TOKEN, UID);

        assertThat(first.status()).isEqualTo("provisioned");
        assertThat(first.deviceToken()).isNotBlank();
        assertThat(params.get("hash")).isEqualTo(DeviceAuthService.sha256Hex(first.deviceToken()));
        assertThat(String.valueOf(params.get("hash"))).isNotEqualTo(first.deviceToken());
        assertThat(sqls).anyMatch(sql -> sql.contains("setup_token_hash = NULL"));

        // Simulate the committed row state after delivery.
        row.put("status", "provisioned");
        row.put("setup_token_hash", null);

        assertThatThrownBy(() -> service.status(SETUP_TOKEN, UID))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void statusRejectsExpiredAssignedSession() {
        Map<String, Object> row = assignedStatusRow();
        row.put("expires_at", Instant.now().plusSeconds(3600));
        row.put("session_expired", true);
        statusRows = List.of(row);

        StatusResponse response = service.status(SETUP_TOKEN, UID);

        assertThat(response.status()).isEqualTo("expired");
        assertThat(response.deviceToken()).isNull();
        assertThat(sqls).anyMatch(sql -> sql.contains("SET status = 'expired'"));
    }

    @Test
    void rotateQueuesWithoutReturningSecretAndExchangeDeliversOnce() {
        ownedDeviceRows = List.of(Map.of("id", DEVICE_ID, "provisioning_status", "active", "device_code", UID));
        pendingFlags = List.of(true, false);
        when(deviceAuth.authenticate(UID, "old-token"))
                .thenReturn(new DeviceAuthService.Device(DEVICE_ID, HIVE_ID, "active"));

        var rotate = service.rotate(DEVICE_ID, ownerId());
        assertThat(rotate.status()).isEqualTo("pending");
        assertThat(rotate.message()).doesNotContain("token");

        var exchanged = service.exchange(UID, "old-token");
        assertThat(exchanged.status()).isEqualTo("rotated");
        assertThat(exchanged.deviceToken()).isNotBlank();
        assertThat(params.get("hash")).isEqualTo(DeviceAuthService.sha256Hex(exchanged.deviceToken()));

        assertThatThrownBy(() -> service.exchange(UID, "old-token"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> assertThat(((ResponseStatusException) error).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void revokeClearsTokenAndMarksDeviceRevoked() {
        ownedDeviceRows = List.of(Map.of("id", DEVICE_ID, "provisioning_status", "active", "device_code", UID));

        var response = service.revoke(DEVICE_ID, ownerId());

        assertThat(response.status()).isEqualTo("revoked");
        assertThat(sqls).anyMatch(sql -> sql.contains("device_token_hash = NULL")
                && sql.contains("provisioning_status = 'revoked'"));
        assertThat(sqls).anyMatch(sql -> sql.contains("status IN ('active', 'pending')"));
    }

    @Test
    void firstReadingActivatesProvisionedDeviceAndSession() {
        service.activateOnFirstReading(DEVICE_ID);

        assertThat(sqls).anyMatch(sql -> sql.contains("provisioning_status = 'active'")
                && sql.contains("IN ('assigned', 'provisioned')"));
        assertThat(sqls).anyMatch(sql -> sql.contains("device_claim_sessions")
                && sql.contains("status = 'active'"));
        assertThat(sqls).anyMatch(sql -> sql.contains("device_factory_registry")
                && sql.contains("status = 'active'"));
    }

    @Test
    void discoveredUsesOnlyFriendlyFarmerFields() {
        discoveredRows = List.of(new DeviceProvisioningDtos.DiscoveredDevice(
                UID, "ESP32", "Ready",
                Instant.parse("2026-11-29T10:00:00Z"),
                Instant.parse("2026-11-29T10:10:00Z")));

        var response = service.discovered();

        assertThat(response.devices()).hasSize(1);
        String payload = response.toString();
        assertThat(payload).doesNotContain("token_hash", "setup_token", "session", "http");
        assertThat(response.devices().get(0).displayLabel()).isEqualTo(UID);
        assertThat(response.devices().get(0).status()).isEqualTo("Ready");
    }

    @Test
    void rotateRequiresOwnership() {
        ownedDeviceRows = List.of();

        assertThatThrownBy(() -> service.rotate(DEVICE_ID, ownerId()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> {
                    ResponseStatusException ex = (ResponseStatusException) error;
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(ex.getReason()).isEqualTo("Device not found");
                });
        verify(jdbc).sql(anyString());
    }

    private BootstrapRequest bootstrapRequest(String secret) {
        return new BootstrapRequest(UID, secret, "ESP32", "1.0.0");
    }

    private ClaimRequest claimRequest(String code) {
        return new ClaimRequest(UID, code, HIVE_ID, "Kitchen sensor");
    }

    private static UUID ownerId() {
        return UUID.fromString(OWNER);
    }

    private static Map<String, Object> registryRow(String uid, String hash) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("device_uid", uid);
        row.put("activation_secret_hash", hash);
        row.put("model", "ESP32");
        row.put("status", "factory_new");
        return row;
    }

    private static Map<String, Object> claimRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", SESSION_ID);
        row.put("device_uid", UID);
        row.put("activation_code_hash", DeviceAuthService.sha256Hex(ACTIVATION_CODE));
        row.put("code_attempts", 0);
        row.put("registry_status", "discovered");
        row.put("model", "ESP32");
        return row;
    }

    private static Map<String, Object> assignedStatusRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", SESSION_ID);
        row.put("device_uid", UID);
        row.put("status", "assigned");
        row.put("setup_token_hash", DeviceAuthService.sha256Hex(SETUP_TOKEN));
        row.put("expires_at", Instant.now().plusSeconds(3600));
        row.put("session_expired", false);
        row.put("linked_device_id", DEVICE_ID);
        row.put("provisioning_status", "assigned");
        return row;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private JdbcClient.StatementSpec fakeSpec(String sql) {
        sqls.add(sql);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        doAnswer(invocation -> {
            String name = invocation.getArgument(0);
            Object value = invocation.getArgument(1);
            params.put(name, value);
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put(name, value);
            paramHistory.add(snapshot);
            return spec;
        }).when(spec).param(anyString(), any());

        JdbcClient.ResultQuerySpec result = mock(JdbcClient.ResultQuerySpec.class);
        when(result.listOfRows()).thenAnswer(ignored -> rowsFor(sql));
        when(result.singleRow()).thenAnswer(ignored -> rowsFor(sql).stream().findFirst().orElse(null));

        JdbcClient.MappedQuerySpec mapped = mock(JdbcClient.MappedQuerySpec.class);
        when(mapped.list()).thenAnswer(ignored -> {
            if (sql.contains("SELECT s.device_uid, r.model, s.status")) return discoveredRows;
            return List.of();
        });
        when(mapped.optional()).thenAnswer(ignored -> singleFor(sql));
        when(mapped.single()).thenAnswer(ignored -> singleFor(sql).orElseThrow());

        when(spec.query()).thenReturn(result);
        when(spec.query(any(Class.class))).thenReturn(mapped);
        when(spec.query(any(RowMapper.class))).thenReturn(mapped);
        when(spec.update()).thenReturn(1);
        return spec;
    }

    private List<Map<String, Object>> rowsFor(String sql) {
        if (sql.contains("device_factory_registry") && sql.contains("activation_secret_hash")) return registryRows;
        if (sql.contains("SELECT 1 FROM public.device_claim_sessions")) return openSessionRows;
        if (sql.contains("s.activation_code_hash")) return claimRows;
        if (sql.contains("RETURNING expires_at")) return insertReturningRows;
        if (sql.contains("d.id AS linked_device_id")) return statusRows;
        if (sql.contains("d.provisioning_status, d.device_code")) return ownedDeviceRows;
        return List.of();
    }

    @SuppressWarnings("unchecked")
    private java.util.Optional<Object> singleFor(String sql) {
        if (sql.contains("SELECT h.name")) return hiveNames.stream().findFirst().map(value -> (Object) value);
        if (sql.contains("SELECT pending_rotation")) {
            if (pendingFlags.isEmpty()) return java.util.Optional.empty();
            int index = Math.min(pendingIndex++, pendingFlags.size() - 1);
            return java.util.Optional.of(pendingFlags.get(index));
        }
        if (sql.contains("RETURNING id")) return java.util.Optional.of(DEVICE_ID);
        return java.util.Optional.empty();
    }
}
