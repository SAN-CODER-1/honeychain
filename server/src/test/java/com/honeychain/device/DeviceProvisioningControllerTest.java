package com.honeychain.device;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.honeychain.config.SecurityConfig;
import com.honeychain.device.DeviceProvisioningDtos.BootstrapResponse;
import com.honeychain.device.DeviceProvisioningDtos.ClaimRequest;
import com.honeychain.device.DeviceProvisioningDtos.ClaimResponse;
import com.honeychain.device.DeviceProvisioningDtos.DiscoveredDevice;
import com.honeychain.device.DeviceProvisioningDtos.DiscoveredResponse;
import com.honeychain.device.DeviceProvisioningDtos.StatusResponse;
import com.honeychain.device.DeviceProvisioningDtos.VerifyPinRequest;
import com.honeychain.device.DeviceProvisioningDtos.VerifyPinResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(DeviceProvisioningController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost/jwks",
        "DB_URL=jdbc:postgresql://localhost:5432/test",
        "DB_USER=test",
        "DB_PASSWORD=test",
        "SUPABASE_URL=http://localhost"
})
class DeviceProvisioningControllerTest {

    private static final String TOKEN = "dashboard-test-token";
    private static final String SUB = "11111111-1111-4111-8111-111111111111";
    private static final String UID = "HC-002";
    private static final UUID HIVE_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private DeviceProvisioningService service;

    @MockBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void stubJwtDecoder() {
        Jwt jwt = Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .claim("sub", SUB)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600))
                .build();
        when(jwtDecoder.decode(TOKEN)).thenReturn(jwt);
    }

    @Test
    void bootstrapIsDeviceAuthenticatedAndReturnsNoTemporaryActivationCode() throws Exception {
        when(service.bootstrap(any())).thenReturn(new BootstrapResponse(
                "discovered", UID, "ESP32", "setup-token", Instant.now().plusSeconds(600)));

        mockMvc.perform(post("/api/device-provisioning/bootstrap")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"device_uid":"HC-002","activation_secret":"factory-secret-1234567890"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.display_label").value(UID))
                .andExpect(jsonPath("$.setup_token").value("setup-token"))
                .andExpect(jsonPath("$.activation_code").doesNotExist());

        verify(service).bootstrap(any());
    }

    @Test
    void statusPollIsDeviceAuthenticated() throws Exception {
        when(service.status("setup-token", UID)).thenReturn(new StatusResponse(
                "discovered", UID, null, Instant.now(), "Waiting"));

        mockMvc.perform(get("/api/device-provisioning/status")
                        .param("device_uid", UID)
                        .header("X-Device-Setup-Token", "setup-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("discovered"));

        verify(service).status("setup-token", UID);
    }

    @Test
    void farmerDiscoveryRequiresJwt() throws Exception {
        mockMvc.perform(get("/api/device-provisioning/discovered"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void farmerDiscoveryReturnsOnlyFriendlyFields() throws Exception {
        when(service.discovered()).thenReturn(new DiscoveredResponse(List.of(
                new DiscoveredDevice(UID, "ESP32", "Ready", Instant.now(), Instant.now().plusSeconds(600)))));

        mockMvc.perform(get("/api/device-provisioning/discovered")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.devices[0].display_label").value(UID))
                .andExpect(jsonPath("$.devices[0].status").value("Ready"))
                .andExpect(jsonPath("$.devices[0].token_hash").doesNotExist())
                .andExpect(jsonPath("$.devices[0].session_id").doesNotExist())
                .andExpect(jsonPath("$.devices[0].pin").doesNotExist())
                .andExpect(jsonPath("$.devices[0].physical_pin_hash").doesNotExist());

        verify(service).discovered();
    }

    @Test
    void verifyPinRequiresJwtAndValidPinShape() throws Exception {
        when(service.verifyPin(any(VerifyPinRequest.class), eq(UUID.fromString(SUB)))).thenReturn(
                new VerifyPinResponse("pin_verified", UID, Instant.now().plusSeconds(300), "PIN verified."));

        mockMvc.perform(post("/api/device-provisioning/verify-pin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"display_label":"HC-002","pin":"638291"}
                                """))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/device-provisioning/verify-pin")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"display_label":"HC-002","pin":"638291"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("pin_verified"));

        mockMvc.perform(post("/api/device-provisioning/verify-pin")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"display_label":"HC-002","pin":"12"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("pin")));
    }

    @Test
    void claimUsesJwtSubjectAndRejectsMissingHive() throws Exception {
        when(service.claim(any(ClaimRequest.class), eq(UUID.fromString(SUB)))).thenReturn(new ClaimResponse(
                "assigned", UID, "Hive A", "Sensor connected."));

        mockMvc.perform(post("/api/device-provisioning/claim")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"display_label":"HC-002","hive_id":"22222222-2222-4222-8222-222222222222"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("assigned"));

        verify(service).claim(any(ClaimRequest.class), eq(UUID.fromString(SUB)));

        mockMvc.perform(post("/api/device-provisioning/claim")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"display_label":"HC-002"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("hiveId")));
    }
}
