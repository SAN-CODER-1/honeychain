package com.honeychain.harvest;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.honeychain.config.SecurityConfig;
import com.honeychain.harvest.HarvestGoalDtos.GoalDto;
import com.honeychain.harvest.HarvestGoalDtos.GoalUpsertRequest;
import com.honeychain.harvest.HarvestGoalDtos.ProgressResponse;
import com.honeychain.harvest.HarvestGoalDtos.StartHarvestResponse;
import java.math.BigDecimal;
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

@WebMvcTest(HarvestGoalController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost/jwks",
        "DB_URL=jdbc:postgresql://localhost:5432/test",
        "DB_USER=test",
        "DB_PASSWORD=test",
        "SUPABASE_URL=http://localhost"
})
class HarvestGoalControllerTest {

    private static final String TOKEN = "goal-test-token";
    private static final String SUB = "11111111-1111-4111-8111-111111111111";

    private final UUID hiveId = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private final UUID goalId = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private final UUID sessionId = UUID.fromString("55555555-5555-4555-8555-555555555555");

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private HarvestGoalService service;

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
    void progressReturnsEstimatedIncreaseAndPreparationMessage() throws Exception {
        GoalDto goal = new GoalDto(
                goalId, hiveId, new BigDecimal("10"), new BigDecimal("25"), Instant.now(),
                "active", new BigDecimal("34.6"), Instant.now(), "aggregate", 3,
                new BigDecimal("9.6"), new BigDecimal("96.0"),
                "harvest_preparation_recommended",
                "Harvest preparation recommended — inspect the hive before harvesting.",
                true, false, null, Instant.now(), Instant.now());
        when(service.progress(hiveId, SUB)).thenReturn(new ProgressResponse(goal, List.of()));

        mockMvc.perform(get("/api/hives/" + hiveId + "/harvest-goal")
                        .header("Authorization", "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.goal.target_kg").value(10))
                .andExpect(jsonPath("$.goal.estimated_increase_kg").value(9.6))
                .andExpect(jsonPath("$.goal.progress_percent").value(96.0))
                .andExpect(jsonPath("$.goal.state").value("harvest_preparation_recommended"))
                .andExpect(jsonPath("$.goal.harvest_recommended").value(true));

        verify(service).progress(hiveId, SUB);
    }

    @Test
    void startHarvestDelegatesToServiceAndReturnsCreated() throws Exception {
        when(service.startHarvest(hiveId, SUB)).thenReturn(new StartHarvestResponse(
                sessionId, hiveId, goalId, new BigDecimal("10"), new BigDecimal("25"),
                new BigDecimal("34.6"), new BigDecimal("9.6"), new BigDecimal("96.0")));

        mockMvc.perform(post("/api/hives/" + hiveId + "/harvest-goal/start-harvest")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.session_id").value(sessionId.toString()))
                .andExpect(jsonPath("$.estimated_increase_kg").value(9.6));

        verify(service).startHarvest(eq(hiveId), eq(SUB));
    }

    @Test
    void upsertCreatesFirstGoalAndReturnsProgress() throws Exception {
        GoalDto goal = new GoalDto(
                goalId, hiveId, new BigDecimal("10"), new BigDecimal("25"), Instant.now(),
                "active", new BigDecimal("25"), Instant.now(), "aggregate", 3,
                BigDecimal.ZERO, BigDecimal.ZERO, "monitoring",
                "Monitoring estimated honey accumulation.", false, false, null,
                Instant.now(), Instant.now());
        when(service.upsert(eq(hiveId), any(GoalUpsertRequest.class), eq(SUB)))
                .thenReturn(new ProgressResponse(goal, List.of()));

        mockMvc.perform(put("/api/hives/" + hiveId + "/harvest-goal")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target_kg\":10,\"baseline_kg\":25}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.goal.id").value(goalId.toString()))
                .andExpect(jsonPath("$.goal.target_kg").value(10))
                .andExpect(jsonPath("$.goal.baseline_kg").value(25))
                .andExpect(jsonPath("$.goal.progress_percent").value(0));

        verify(service).upsert(eq(hiveId), any(GoalUpsertRequest.class), eq(SUB));
    }

    @Test
    void upsertRejectsNonPositiveTargetBeforeCallingService() throws Exception {
        mockMvc.perform(put("/api/hives/" + hiveId + "/harvest-goal")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target_kg\":0}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
    }

    @Test
    void missingJwtIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/hives/" + hiveId + "/harvest-goal"))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(service);
    }
}
