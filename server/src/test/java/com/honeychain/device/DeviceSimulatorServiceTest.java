package com.honeychain.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.honeychain.common.DeviceAuthService;
import com.honeychain.device.DeviceSimulatorService.FactoryDevice;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

class DeviceSimulatorServiceTest {

    @Test
    void seedCreatesFactoryDeviceWithHashedSecretAndPin() {
        JdbcClient jdbc = mock(JdbcClient.class);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        when(jdbc.sql(anyString())).thenReturn(spec);
        when(spec.param(anyString(), any())).thenReturn(spec);
        when(spec.update()).thenReturn(1);

        DeviceSimulatorService service = new DeviceSimulatorService(jdbc);
        FactoryDevice device = service.seedFactoryDevice(null);

        assertThat(device.deviceUid()).matches("^HC-SIM-[0-9A-F]{8}$");
        assertThat(device.activationSecret()).hasSizeGreaterThanOrEqualTo(32);
        assertThat(device.physicalPin()).matches("^\\d{6}$");
        assertThat(device.model()).isEqualTo("ESP32");
        assertThat(device.status()).isEqualTo("factory_new");

        ArgumentCaptor<Object> secretCaptor = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> pinCaptor = ArgumentCaptor.forClass(Object.class);
        verify(spec).param(eq("secretHash"), secretCaptor.capture());
        verify(spec).param(eq("pinHash"), pinCaptor.capture());

        String secretHash = (String) secretCaptor.getValue();
        String pinHash = (String) pinCaptor.getValue();
        assertThat(secretHash).matches("^[0-9a-f]{64}$");
        assertThat(secretHash).isEqualTo(DeviceAuthService.sha256Hex(device.activationSecret()));
        assertThat(pinHash).isNotEqualTo(device.physicalPin());
        assertThat(DeviceAuthService.verifyPin(device.physicalPin(), pinHash)).isTrue();
        assertThat(DeviceAuthService.verifyPin("000000".equals(device.physicalPin()) ? "111111" : "000000", pinHash))
                .isFalse();
    }

    @Test
    void seedRetriesWithNewUidOnCollision() {
        JdbcClient jdbc = mock(JdbcClient.class);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        when(jdbc.sql(anyString())).thenReturn(spec);
        when(spec.param(anyString(), any())).thenReturn(spec);
        when(spec.update()).thenReturn(0, 1);

        DeviceSimulatorService service = new DeviceSimulatorService(jdbc);
        FactoryDevice device = service.seedFactoryDevice("ESP32-SIM");

        assertThat(device.model()).isEqualTo("ESP32-SIM");
        verify(spec, times(2)).update();
    }

    @Test
    void seedRejectsOverlongModel() {
        JdbcClient jdbc = mock(JdbcClient.class);
        DeviceSimulatorService service = new DeviceSimulatorService(jdbc);

        assertThatThrownBy(() -> service.seedFactoryDevice("x".repeat(61)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void simulatorBeansAreDisabledByDefault() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(JdbcClient.class, () -> mock(JdbcClient.class))
                .withUserConfiguration(DeviceSimulatorService.class, DeviceSimulatorController.class);

        runner.run(context -> {
            assertThat(context).doesNotHaveBean(DeviceSimulatorService.class);
            assertThat(context).doesNotHaveBean(DeviceSimulatorController.class);
        });

        runner.withPropertyValues("honeychain.device-simulator.enabled=true").run(context -> {
            assertThat(context).hasSingleBean(DeviceSimulatorService.class);
            assertThat(context).hasSingleBean(DeviceSimulatorController.class);
        });
    }
}
