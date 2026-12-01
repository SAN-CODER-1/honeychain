package com.honeychain.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.honeychain.common.DeviceAuthService;
import com.honeychain.common.DeviceAuthService.Device;
import com.honeychain.device.DeviceProvisioningService;
import com.honeychain.ingest.IngestDtos.HealthRequest;
import com.honeychain.ingest.IngestDtos.ReadingRequest;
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

    private IngestService service;
    private final StringBuilder sqlLog = new StringBuilder();

    @BeforeEach
    void setUp() {
        service = new IngestService(jdbc, auth, provisioning);
        when(auth.authenticate(UID, "device-token")).thenReturn(new Device(DEVICE_ID, HIVE_ID, "provisioned"));
        when(jdbc.sql(anyString())).thenAnswer(invocation -> fakeSpec(invocation.getArgument(0)));
    }

    @Test
    void acceptedReadingActivatesProvisionedDevice() {
        service.recordReading(reading(), "device-token");

        assertThat(sqlLog.toString()).contains("INSERT INTO public.sensor_readings");
        verify(provisioning).activateOnFirstReading(DEVICE_ID);
    }

    @Test
    void healthReportDoesNotActivateDevice() {
        service.recordHealth(new HealthRequest(
                UID, new BigDecimal("3.9"), -58, 91, -58, 3600L, "ok", Instant.now()), "device-token");

        verify(provisioning, never()).activateOnFirstReading(any());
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
        when(mapped.optional()).thenReturn(java.util.Optional.empty());
        when(spec.query()).thenReturn(result);
        when(spec.query(any(Class.class))).thenReturn(mapped);
        when(spec.update()).thenReturn(1);
        return spec;
    }
}
