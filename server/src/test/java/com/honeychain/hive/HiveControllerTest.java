package com.honeychain.hive;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.honeychain.config.SecurityConfig;
import com.honeychain.hive.HiveDtos.Hive;
import com.honeychain.hive.HiveDtos.LatestCompat;
import com.honeychain.hive.HiveDtos.Opening;
import com.honeychain.hive.HiveDtos.Openings;
import com.honeychain.hive.HiveDtos.Reading;
import com.honeychain.hive.HiveDtos.Summary;
import com.honeychain.hive.HiveDtos.Telemetry;
import com.honeychain.hive.HiveDtos.TelemetryPoint;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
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

/** Real Spring Security filters with a mocked JwtDecoder, so 401 is exercised honestly. */
@WebMvcTest(HiveController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost/jwks",
        "DB_URL=jdbc:postgresql://localhost:5432/test",
        "DB_USER=test",
        "DB_PASSWORD=test",
        "SUPABASE_URL=http://localhost"
})
class HiveControllerTest {

    private static final String TOKEN = "module1-test-token";
    private static final String SUB = "11111111-1111-4111-8111-111111111111";

    private final UUID hiveId = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private final UUID apiaryId = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private final UUID deviceId = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private final UUID openingId = UUID.fromString("55555555-5555-4555-8555-555555555555");

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private HiveService service;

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
    void listReturnsSnakeCaseHivesAndPassesJwtSubject() throws Exception {
        when(service.list(SUB)).thenReturn(List.of(hive()));

        authorizedGet("/api/hives")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hives[0].id").value(hiveId.toString()))
                .andExpect(jsonPath("$.hives[0].hive_code").value("HIVE-001"))
                .andExpect(jsonPath("$.hives[0].apiary_name").value("Test Apiary"))
                .andExpect(jsonPath("$.hives[0].location").value(nullValue()))
                .andExpect(jsonPath("$.hives[0].installed_at").value("2026-01-10"))
                .andExpect(jsonPath("$.hives[0].device_status").value("active"))
                .andExpect(jsonPath("$.hives[0].is_sample").value(true))
                .andExpect(jsonPath("$.hives[0].latest_reading.source").value("aggregate"));

        verify(service).list(SUB);
    }

    @Test
    void summaryReturnsSnakeCaseCounts() throws Exception {
        when(service.summary(SUB)).thenReturn(new Summary(
                BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO));

        authorizedGet("/api/hives/summary")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total_apiaries").value(1))
                .andExpect(jsonPath("$.total_hives").value(1))
                .andExpect(jsonPath("$.healthy_hives").value(1))
                .andExpect(jsonPath("$.warning_hives").value(0))
                .andExpect(jsonPath("$.devices_active").value(1))
                .andExpect(jsonPath("$.stale_hives").value(0));

        verify(service).summary(SUB);
    }

    @Test
    void detailReturnsOneHiveAndNotFoundForForeignId() throws Exception {
        when(service.get(hiveId, SUB)).thenReturn(hive());
        UUID foreignId = UUID.fromString("66666666-6666-4666-8666-666666666666");
        when(service.get(foreignId, SUB))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Hive not found"));

        authorizedGet("/api/hives/" + hiveId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(hiveId.toString()))
                .andExpect(jsonPath("$.name").value("Hive 1"));

        authorizedGet("/api/hives/" + foreignId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Hive not found"));
    }

    @Test
    void telemetryReturnsPointsAndClampsLimit() throws Exception {
        Instant from = Instant.parse("2026-11-21T00:00:00Z");
        Instant to = Instant.parse("2026-11-28T00:00:00Z");
        Telemetry telemetry = new Telemetry(hiveId, List.of(point()), false);
        when(service.telemetry(eq(hiveId), eq(SUB), eq(from), eq(to), eq(1008))).thenReturn(telemetry);
        when(service.telemetry(eq(hiveId), eq(SUB), any(Instant.class), any(Instant.class), eq(4320)))
                .thenReturn(telemetry);

        authorizedGet("/api/hives/" + hiveId + "/telemetry?from=" + from + "&to=" + to + "&limit=1008")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hive_id").value(hiveId.toString()))
                .andExpect(jsonPath("$.points[0].sample_count").value(180))
                .andExpect(jsonPath("$.points[0].source").value("aggregate"))
                .andExpect(jsonPath("$.truncated").value(false));

        authorizedGet("/api/hives/" + hiveId + "/telemetry?limit=99999")
                .andExpect(status().isOk());

        verify(service).telemetry(eq(hiveId), eq(SUB), eq(from), eq(to), eq(1008));
        verify(service).telemetry(eq(hiveId), eq(SUB), any(Instant.class), any(Instant.class), eq(4320));
    }

    @Test
    void telemetryRejectsInvalidInstantsAndLimits() throws Exception {
        authorizedGet("/api/hives/" + hiveId + "/telemetry?from=not-an-instant")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("from")));

        authorizedGet("/api/hives/" + hiveId + "/telemetry?to=2026-13-01")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("to")));

        authorizedGet("/api/hives/" + hiveId + "/telemetry?from=2026-11-28T00:00:00Z&to=2026-11-27T00:00:00Z")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("from")));

        authorizedGet("/api/hives/" + hiveId + "/telemetry?limit=abc")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("limit")));

        authorizedGet("/api/hives/" + hiveId + "/telemetry?limit=0")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("limit")));

        verify(service, never()).telemetry(any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    void openingsReturnsMappedFieldsWithDefaultLimit() throws Exception {
        when(service.openings(hiveId, SUB, 50)).thenReturn(new Openings(List.of(opening())));

        authorizedGet("/api/hives/" + hiveId + "/openings")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openings[0].id").value(openingId.toString()))
                .andExpect(jsonPath("$.openings[0].hive_id").value(hiveId.toString()))
                .andExpect(jsonPath("$.openings[0].reason").value("sensor_detected"))
                .andExpect(jsonPath("$.openings[0].opened_at").value("2026-11-28T09:00:00Z"))
                .andExpect(jsonPath("$.openings[0].closed_at").value(nullValue()))
                .andExpect(jsonPath("$.openings[0].duration_minutes").value(3));

        verify(service).openings(hiveId, SUB, 50);
    }

    @Test
    void latestAliasKeepsLegacyJsonKeys() throws Exception {
        when(service.latest(hiveId, SUB)).thenReturn(new LatestCompat(reading(), List.of(point())));

        authorizedGet("/api/hives/" + hiveId + "/latest")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.latest_reading.recorded_at").value("2026-11-28T10:00:00Z"))
                .andExpect(jsonPath("$.latest_reading.source").value("aggregate"))
                .andExpect(jsonPath("$.last_24h_10min_aggregates[0].sample_count").value(180));

        verify(service).latest(hiveId, SUB);
    }

    @Test
    void observationsReturnsAdvisoryPayload() throws Exception {
        HiveDtos.Observation observation = new HiveDtos.Observation(
                UUID.fromString("77777777-7777-4777-8777-777777777777"), hiveId,
                "bee_activity", 120, Boolean.TRUE, new BigDecimal("0.93"),
                "SAMPLE-DATA-v1", true, Instant.parse("2026-11-28T08:00:00Z"), true);
        when(service.observations(hiveId, SUB)).thenReturn(new HiveDtos.Observations(List.of(observation)));

        authorizedGet("/api/hives/" + hiveId + "/observations")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.observations[0].observation_type").value("bee_activity"))
                .andExpect(jsonPath("$.observations[0].advisory").value(true))
                .andExpect(jsonPath("$.observations[0].is_sample").value(true));

        verify(service).observations(hiveId, SUB);
    }

    @Test
    void createReturnsCreatedHiveAndValidatesInput() throws Exception {
        when(service.create(any(), eq(SUB))).thenReturn(hive());

        mockMvc.perform(post("/api/hives")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"apiary_id":"33333333-3333-4333-8333-333333333333",
                                 "hive_code":"HIVE-002","name":"Hive 2"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(hiveId.toString()))
                .andExpect(jsonPath("$.hive_code").value("HIVE-001"));

        verify(service).create(any(), eq(SUB));

        mockMvc.perform(post("/api/hives")
                        .header("Authorization", "Bearer " + TOKEN)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"apiary_id":"33333333-3333-4333-8333-333333333333",
                                 "hive_code":" ","name":""}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createRejectsUnauthenticatedRequest() throws Exception {
        mockMvc.perform(post("/api/hives")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"apiary_id\":\"33333333-3333-4333-8333-333333333333\",\"hive_code\":\"H\",\"name\":\"N\"}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test
    void missingJwtIsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/hives"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    private org.springframework.test.web.servlet.ResultActions authorizedGet(String url) throws Exception {
        return mockMvc.perform(get(url).header("Authorization", "Bearer " + TOKEN));
    }

    private Hive hive() {
        return new Hive(hiveId, "HIVE-001", "Hive 1", apiaryId, "Test Apiary", "healthy",
                null, LocalDate.parse("2026-01-10"), deviceId, "active",
                Instant.parse("2026-11-28T10:00:00Z"), Instant.parse("2026-11-28T10:00:00Z"), Instant.parse("2026-11-28T10:00:00Z"), reading(), true);
    }

    private Reading reading() {
        return new Reading(Instant.parse("2026-11-28T10:00:00Z"),
                new BigDecimal("34.2"), new BigDecimal("61.5"), new BigDecimal("28.4"),
                false, "aggregate");
    }

    private TelemetryPoint point() {
        return new TelemetryPoint(Instant.parse("2026-11-28T10:00:00Z"),
                new BigDecimal("34.2"), new BigDecimal("61.5"), new BigDecimal("28.4"),
                new BigDecimal("180"), "aggregate");
    }

    private Opening opening() {
        return new Opening(openingId, hiveId, "sensor_detected",
                Instant.parse("2026-11-28T09:00:00Z"), null, BigDecimal.valueOf(3));
    }
}
