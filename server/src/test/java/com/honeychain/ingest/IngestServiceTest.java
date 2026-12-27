package com.honeychain.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.honeychain.common.DeviceAuthService;
import com.honeychain.common.DeviceAuthService.Device;
import com.honeychain.device.DeviceEventService;
import com.honeychain.device.DeviceProvisioningService;
import com.honeychain.ingest.IngestDtos.HealthRequest;
import com.honeychain.ingest.IngestDtos.HeartbeatRequest;
import com.honeychain.ingest.IngestDtos.ReadingRequest;
import com.honeychain.ratelimit.RateLimitExceededException;
import com.honeychain.ratelimit.RateLimitProperties;
import com.honeychain.ratelimit.RateLimitService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.simple.JdbcClient;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class IngestServiceTest {

    private static final String UID = "HC-002";
    private static final UUID DEVICE_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID HIVE_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Mock
    private JdbcClient jdbc;

    @Mock
    private DeviceAuthService auth;

    @Mock
    private DeviceProvisioningService provisioning;

    @Mock
    private DeviceEventService events;

    private IngestService service;
    private RateLimitProperties rateLimitProperties;
    private final StringBuilder sqlLog = new StringBuilder();
    private int sensorInsertRows = 1;
    private int healthInsertRows = 1;
    private boolean newerReadingExists = false;

    @BeforeEach
    void setUp() {
        rateLimitProperties = new RateLimitProperties();
        rateLimitProperties.setEnabled(true);
        rateLimitProperties.setIngestPerDevice(60);
        service = newService();
        when(auth.authenticate(UID, "device-token")).thenReturn(new Device(DEVICE_ID, HIVE_ID, "provisioned"));
        when(jdbc.sql(anyString())).thenAnswer(invocation -> fakeSpec(invocation.getArgument(0)));
    }

    private IngestService newService() {
        RateLimitService limiter = new RateLimitService(null, rateLimitProperties);
        return new IngestService(jdbc, auth, provisioning, events, limiter, rateLimitProperties);
    }

    @Test
    void acceptedReadingActivatesProvisionedDevice() {
        service.recordReading(reading(), "device-token");

        assertThat(sqlLog.toString()).contains("INSERT INTO public.sensor_readings");
        assertThat(sqlLog.toString())
                .contains("last_telemetry_at = NOW()")
                .doesNotContain("INTERVAL '30 seconds'");
        verify(provisioning).activateOnFirstReading(DEVICE_ID);
    }

    @Test
    void duplicateReadingSkipsHiveWeightAndDeviceSideEffects() {
        sensorInsertRows = 0;
        service.recordReading(reading(), "device-token");

        assertThat(sqlLog.toString())
                .doesNotContain("UPDATE public.hives")
                .doesNotContain("UPDATE public.devices");
        verify(provisioning, never()).activateOnFirstReading(any());
    }

    @Test
    void acceptedReadingGuardsManagedWeightAgainstOlderReadings() {
        service.recordReading(reading(), "device-token");

        assertThat(sqlLog.toString())
                .contains("weight_updated_at IS NULL OR weight_updated_at <= CAST(:at AS timestamptz)");
    }

    @Test
    void invalidWeightRecordsAnomalyWithJsonbMetadata() {
        ReadingRequest invalid = new ReadingRequest(
                UID, new BigDecimal("34.2"), new BigDecimal("61.5"), new BigDecimal("-1"),
                null, Instant.parse("2026-11-29T10:00:00Z"), null, null);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> service.recordReading(invalid, "device-token"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(sqlLog.toString())
                .contains("WEIGHT_ANOMALY")
                .contains("jsonb_build_object");
    }

    @Test
    void futureTimestampIsRejectedBeforeAnySensorWrite() {
        ReadingRequest future = new ReadingRequest(
                UID, new BigDecimal("34.2"), new BigDecimal("61.5"), new BigDecimal("28.4"),
                null, Instant.now().plusSeconds(3600), null, null);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> service.recordReading(future, "device-token"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .satisfies(error -> assertThat(((org.springframework.web.server.ResponseStatusException) error)
                        .getStatusCode()).isEqualTo(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY));
        assertThat(sqlLog.toString()).doesNotContain("INSERT INTO public.sensor_readings");
        verify(provisioning, never()).activateOnFirstReading(any());
    }

    @Test
    void outOfOrderReadingDoesNotMutateDoorState() {
        newerReadingExists = true;
        ReadingRequest doorOpen = new ReadingRequest(
                UID, new BigDecimal("34.2"), new BigDecimal("61.5"), new BigDecimal("28.4"),
                true, Instant.parse("2026-11-29T10:00:00Z"), null, null);

        service.recordReading(doorOpen, "device-token");

        assertThat(sqlLog.toString()).doesNotContain("INSERT INTO public.device_state");
    }

    @Test
    void healthReportDoesNotActivateDevice() {
        service.recordHealth(new HealthRequest(
                UID, new BigDecimal("3.9"), -58, 91, -58, 3600L, "ok", Instant.now()), "device-token");

        verify(provisioning, never()).activateOnFirstReading(any());
    }

    @Test
    void duplicateHealthReportSkipsConnectivityAndEventSideEffects() {
        healthInsertRows = 0;
        service.recordHealth(new HealthRequest(
                UID, new BigDecimal("3.9"), -58, 91, -58, 3600L, "ok", Instant.now()), "device-token");

        assertThat(sqlLog.toString())
                .contains("INSERT INTO public.device_health")
                .doesNotContain("UPDATE public.devices")
                .doesNotContain("SELECT CASE WHEN last_seen_at IS NULL");
        verify(events, never()).recordIfNoRecent(any(), anyString(), anyInt(), anyString(), anyString(), anyString(), any(), any(), any());
    }

    @Test
    void heartbeatUpdatesLastSeenAndReturnsServerTime() {
        var response = service.heartbeat(new HeartbeatRequest(UID, "1.0.0", 120L, -55, 100000L, "healthy", Instant.now()), "device-token");

        assertThat(response.status()).isEqualTo("ok");
        assertThat(response.serverTime()).isNotNull();
        assertThat(response.nextHeartbeatSeconds()).isEqualTo(30);
        assertThat(sqlLog.toString())
                .contains("last_heartbeat_at = NOW()")
                .doesNotContain("INTERVAL '30 seconds'");
        verify(provisioning).activateOnFirstReading(DEVICE_ID);
    }

    @Test
    void perDeviceIngestLimitRejectsBurstAfterAuthentication() {
        rateLimitProperties.setIngestPerDevice(1);
        IngestService limited = newService();

        limited.recordReading(reading(), "device-token");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> limited.recordReading(reading(), "device-token"))
                .isInstanceOf(RateLimitExceededException.class)
                .satisfies(error -> assertThat(((RateLimitExceededException) error).decision().allowed())
                        .isFalse());

        // Rejected requests never reach persistence side effects.
        verify(provisioning, org.mockito.Mockito.times(1)).activateOnFirstReading(DEVICE_ID);
    }

    private ReadingRequest reading() {
        return new ReadingRequest(
                UID, new BigDecimal("34.2"), new BigDecimal("61.5"), new BigDecimal("28.4"),
                null, Instant.parse("2026-11-29T10:00:00Z"), null, null);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private JdbcClient.StatementSpec fakeSpec(String sql) {
        sqlLog.append(sql).append('\n');
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        when(spec.param(anyString(), any())).thenReturn(spec);
        JdbcClient.ResultQuerySpec result = mock(JdbcClient.ResultQuerySpec.class);
        when(result.listOfRows()).thenReturn(java.util.List.of());
        JdbcClient.MappedQuerySpec mapped = mock(JdbcClient.MappedQuerySpec.class);
        when(mapped.optional()).thenAnswer(invocation ->
                sql.contains("recorded_at > :at")
                        ? java.util.Optional.of(newerReadingExists)
                        : java.util.Optional.empty());
        when(spec.query()).thenReturn(result);
        when(spec.query(any(Class.class))).thenReturn(mapped);
        when(spec.update()).thenReturn(
                sql.contains("INSERT INTO public.sensor_readings") ? sensorInsertRows
                        : sql.contains("INSERT INTO public.device_health") ? healthInsertRows : 1);
        return spec;
    }
}
