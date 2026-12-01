package com.honeychain.harvest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class HarvestServiceTest {

    private static final String OWNER_FILTER = "a.created_by = CAST(:uid AS uuid)";

    private final UUID sessionId = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private final String uid = "11111111-1111-4111-8111-111111111111";

    @Mock
    private JdbcClient jdbc;

    private HarvestService service;
    private final List<String> sqls = new ArrayList<>();
    private final Map<String, Object> params = new LinkedHashMap<>();
    private List<Map<String, Object>> sessionRows = List.of();
    private List<Map<String, Object>> eventRows = List.of();

    @BeforeEach
    void setUp() {
        service = new HarvestService(jdbc);
        when(jdbc.sql(anyString())).thenAnswer(invocation -> fakeSpec(invocation.getArgument(0)));
    }

    @Test
    void getReturnsSessionAndEventsWhenOwned() {
        sessionRows = List.of(Map.of("id", sessionId, "status", "awaiting_confirmation"));
        eventRows = List.of(Map.of("event_type", "session_started"));

        Map<String, Object> result = service.get(sessionId, uid);

        assertThat(result.get("session")).isEqualTo(sessionRows.get(0));
        assertThat(result.get("events")).isEqualTo(eventRows);
        assertThat(sqls).hasSize(2).allSatisfy(sql -> assertThat(sql).contains(OWNER_FILTER));
        assertThat(params.get("s")).isEqualTo(sessionId);
        assertThat(params.get("uid")).isEqualTo(uid);
    }

    @Test
    void getReturns404WhenSessionNotOwnedOrMissing() {
        sessionRows = List.of();

        assertThatThrownBy(() -> service.get(sessionId, uid))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(error -> {
                    ResponseStatusException ex = (ResponseStatusException) error;
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(ex.getReason()).isEqualTo("Harvest session not found");
                });
    }

    private JdbcClient.StatementSpec fakeSpec(String sql) {
        sqls.add(sql);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        doAnswer(invocation -> {
            params.put(invocation.getArgument(0), invocation.getArgument(1));
            return spec;
        }).when(spec).param(anyString(), any());

        JdbcClient.ResultQuerySpec result = mock(JdbcClient.ResultQuerySpec.class);
        when(result.listOfRows()).thenAnswer(ignored -> sql.contains("harvest_session_events") ? eventRows : sessionRows);
        when(spec.query()).thenReturn(result);
        return spec;
    }
}
