package com.honeychain.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.honeychain.device.DeviceDtos.CreateRequest;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class DeviceServiceTest {

    private static final UUID HIVE_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final String OWNER = "11111111-1111-4111-8111-111111111111";

    @Mock
    private JdbcClient jdbc;

    @Test
    void duplicateDeviceCodeReturnsConflictInsteadOfServerError() {
        when(jdbc.sql(anyString())).thenAnswer(invocation -> fakeSpec(invocation.getArgument(0)));
        DeviceService service = new DeviceService(jdbc);

        assertThatThrownBy(() -> service.create(
                new CreateRequest("HC-002", HIVE_ID, "Hive sensor", "inactive"),
                UUID.fromString(OWNER)))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> {
                    ResponseStatusException ex = (ResponseStatusException) error;
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(ex.getReason()).isEqualTo("Device code already exists");
                });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private JdbcClient.StatementSpec fakeSpec(String sql) {
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        when(spec.param(anyString(), any())).thenReturn(spec);
        JdbcClient.MappedQuerySpec mapped = mock(JdbcClient.MappedQuerySpec.class);
        if (sql.contains("INSERT INTO public.devices")) {
            when(mapped.single()).thenThrow(new DuplicateKeyException("duplicate device_code"));
        } else {
            when(mapped.optional()).thenReturn(Optional.of(HIVE_ID));
        }
        when(spec.query(UUID.class)).thenReturn(mapped);
        return spec;
    }
}
