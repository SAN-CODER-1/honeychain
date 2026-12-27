package com.honeychain.notification;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.honeychain.config.SecurityConfig;
import com.honeychain.notification.NotificationDtos.NotificationItem;
import com.honeychain.notification.NotificationDtos.NotificationList;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(NotificationController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost/jwks",
        "DB_URL=jdbc:postgresql://localhost:5432/test",
        "DB_USER=test",
        "DB_PASSWORD=test",
        "SUPABASE_URL=http://localhost"
})
class NotificationControllerTest {

    private static final String TOKEN = "notification-test-token";
    private static final String SUB = "11111111-1111-4111-8111-111111111111";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private NotificationService service;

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
    void requiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/notifications"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void returnsFeedScopedToJwtSubject() throws Exception {
        when(service.list(SUB)).thenReturn(new NotificationList(List.of(
                new NotificationItem(
                        "harvest-goal:8", "harvest_goal", "success",
                        "HIVE-001 harvest goal reached",
                        "Estimated honey accumulation reached 100% of the 10 kg target.",
                        "/hives/22222222-2222-4222-8222-222222222222",
                        Instant.parse("2026-12-27T10:00:00Z"))
        )));

        mockMvc.perform(get("/api/notifications").header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notifications.length()").value(1))
                .andExpect(jsonPath("$.notifications[0].id").value("harvest-goal:8"))
                .andExpect(jsonPath("$.notifications[0].severity").value("success"))
                .andExpect(jsonPath("$.notifications[0].action_url")
                        .value("/hives/22222222-2222-4222-8222-222222222222"))
                .andExpect(jsonPath("$.notifications[0].created_at").exists());

        verify(service).list(SUB);
    }
}
