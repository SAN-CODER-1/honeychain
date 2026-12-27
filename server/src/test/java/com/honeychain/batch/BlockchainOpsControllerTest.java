package com.honeychain.batch;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.honeychain.config.SecurityConfig;
import com.honeychain.user.UserService;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

@WebMvcTest(BlockchainOpsController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost/jwks",
        "DB_URL=jdbc:postgresql://localhost:5432/test",
        "DB_USER=test",
        "DB_PASSWORD=test",
        "SUPABASE_URL=http://localhost"
})
class BlockchainOpsControllerTest {

    private static final String TOKEN = "ops-test-token";
    private static final String SUB = "11111111-1111-4111-8111-111111111111";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private BlockchainOpsService ops;

    @MockBean
    private UserService users;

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
    void adminCanReadWorkerStatus() throws Exception {
        when(users.isAdmin(SUB)).thenReturn(true);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("enabled", true);
        body.put("configured", true);
        body.put("last_result", "ok");
        when(ops.status()).thenReturn(body);

        mockMvc.perform(get("/api/blockchain/worker/status")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.last_result").value("ok"))
                .andExpect(jsonPath("$.signer_private_key").doesNotExist());
    }

    @Test
    void nonAdminIsForbiddenFromStatusAndRun() throws Exception {
        when(users.isAdmin(SUB)).thenReturn(false);

        mockMvc.perform(get("/api/blockchain/worker/status")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", containsString("Admin role required")));
        mockMvc.perform(post("/api/blockchain/worker/run")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isForbidden());
        verifyNoInteractions(ops);
    }

    @Test
    void adminCanTriggerImmediateCycle() throws Exception {
        when(users.isAdmin(SUB)).thenReturn(true);
        when(ops.runNow()).thenReturn(Map.of("cycle_ran", true, "last_result", "ok"));

        mockMvc.perform(post("/api/blockchain/worker/run")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cycle_ran").value(true));

        verify(ops).runNow();
    }

    @Test
    void adminRunReturnsConflictWhenWorkerDisabled() throws Exception {
        when(users.isAdmin(SUB)).thenReturn(true);
        when(ops.runNow()).thenThrow(new ResponseStatusException(
                HttpStatus.CONFLICT, "Blockchain worker is disabled."));

        mockMvc.perform(post("/api/blockchain/worker/run")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", containsString("disabled")));
    }

    @Test
    void missingJwtIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/blockchain/worker/status"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(ops);
    }
}
