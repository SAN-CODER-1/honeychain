package com.honeychain.user;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.honeychain.config.SecurityConfig;
import com.honeychain.user.UserDtos.Profile;
import java.time.Instant;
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

@WebMvcTest(UserController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost/jwks",
        "DB_URL=jdbc:postgresql://localhost:5432/test",
        "DB_USER=test",
        "DB_PASSWORD=test",
        "SUPABASE_URL=http://localhost"
})
class UserControllerTest {

    private static final String TOKEN = "user-test-token";
    private static final String SUB = "11111111-1111-4111-8111-111111111111";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private UserService service;

    @MockBean
    private JwtDecoder jwtDecoder;

    @BeforeEach
    void stubJwtDecoder() {
        Jwt jwt = Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .claim("sub", SUB)
                .claim("email", "bee@example.com")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(600))
                .build();
        when(jwtDecoder.decode(TOKEN)).thenReturn(jwt);
    }

    @Test
    void meReturnsProfileFromJwtSubject() throws Exception {
        when(service.me(SUB, "bee@example.com")).thenReturn(profile());

        mockMvc.perform(get("/api/me").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(SUB))
                .andExpect(jsonPath("$.email").value("bee@example.com"))
                .andExpect(jsonPath("$.role").value("beekeeper"));

        verify(service).me(SUB, "bee@example.com");
    }

    @Test
    void putRejectsRoleChange() throws Exception {
        when(service.update(eq(SUB), anyMap())).thenThrow(
                new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST, "role cannot be changed"));

        mockMvc.perform(put("/api/me")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"admin\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("role")));
    }

    @Test
    void missingJwtIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/me")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    private Profile profile() {
        return new Profile(UUID.fromString(SUB), "bee@example.com", "Bea", null, null,
                "beekeeper", Instant.parse("2026-11-28T10:00:00Z"), Instant.parse("2026-11-28T10:00:00Z"));
    }
}
