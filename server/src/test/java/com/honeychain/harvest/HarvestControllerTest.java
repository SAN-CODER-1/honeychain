package com.honeychain.harvest;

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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

@WebMvcTest(HarvestController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost/jwks",
        "DB_URL=jdbc:postgresql://localhost:5432/test",
        "DB_USER=test",
        "DB_PASSWORD=test",
        "SUPABASE_URL=http://localhost"
})
class HarvestControllerTest {

    private static final String TOKEN = "harvest-test-token";
    private static final String SUB = "11111111-1111-4111-8111-111111111111";

    private final UUID sessionId = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private HarvestService service;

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
    void getReturnsOwnedSession() throws Exception {
        when(service.get(sessionId, SUB)).thenReturn(Map.of(
                "session", Map.of("id", sessionId.toString(), "status", "awaiting_confirmation"),
                "events", List.of()));

        mockMvc.perform(get("/api/harvest-sessions/" + sessionId)
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.id").value(sessionId.toString()))
                .andExpect(jsonPath("$.session.status").value("awaiting_confirmation"));

        verify(service).get(sessionId, SUB);
    }

    @Test
    void getReturnsNotFoundForForeignOrMissingSession() throws Exception {
        when(service.get(eq(sessionId), any())).thenThrow(
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Harvest session not found"));

        mockMvc.perform(get("/api/harvest-sessions/" + sessionId)
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", containsString("Harvest session not found")));
    }

    @Test
    void negativeFinalWeightIsRejectedByValidation() throws Exception {
        mockMvc.perform(post("/api/harvest-sessions/" + sessionId + "/final-weight")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"finalWeightKg\": -5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("finalWeightKg")));
        verifyNoInteractions(service);
    }

    @Test
    void zeroOrNegativeConfirmedQuantityIsRejectedByValidation() throws Exception {
        mockMvc.perform(post("/api/harvest-sessions/" + sessionId + "/confirm")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmedQuantityKg\": 0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("confirmedQuantityKg")));
        verifyNoInteractions(service);
    }

    @Test
    void missingJwtIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/harvest-sessions/" + sessionId))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }
}
