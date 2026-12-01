package com.honeychain.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.honeychain.user.UserDtos.Profile;
import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.OffsetDateTime;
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
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    private static final String UID = "11111111-1111-4111-8111-111111111111";

    @Mock
    private JdbcClient jdbc;

    private UserService service;
    private final List<String> sqls = new ArrayList<>();
    private final Map<String, Object> params = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        service = new UserService(jdbc);
        lenient().when(jdbc.sql(anyString())).thenAnswer(invocation -> fakeSpec(invocation.getArgument(0)));
    }

    @Test
    void meLazilyInsertsProfileForCaller() {
        Profile profile = service.me(UID, "bee@example.com");

        assertThat(profile.id()).isEqualTo(UUID.fromString(UID));
        assertThat(profile.email()).isEqualTo("bee@example.com");
        assertThat(profile.role()).isEqualTo("beekeeper");
        assertThat(sqls.get(0)).contains("INSERT INTO public.profiles")
                .contains("COALESCE(:email, (SELECT email FROM auth.users")
                .contains("ON CONFLICT (id) DO NOTHING");
        assertThat(sqls.get(1)).contains("WHERE id = CAST(:id AS uuid)");
        assertThat(params.get("email")).isEqualTo("bee@example.com");
        assertThat(params.get("id")).isEqualTo(UUID.fromString(UID));
    }

    @Test
    void meFallsBackToAuthUsersWhenJwtEmailIsMissing() {
        Profile profile = service.me(UID, null);

        assertThat(profile.email()).isEqualTo("bee@example.com");
        assertThat(params.get("email")).isNull();
        assertThat(sqls.get(0)).contains("SELECT email FROM auth.users");
    }

    @Test
    void updateRejectsRoleIdEmailAndUnknownFields() {
        assertThatThrownBy(() -> service.update(UID, Map.of("role", "admin")))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.update(UID, Map.of("id", UID)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.update(UID, Map.of("email", "x@example.com")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.update(UID, Map.of("unknown", "value")))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getReason()).contains("Unknown field"));
    }

    @Test
    void updateOnlyTouchesCallerRowAndAllowedFields() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("full_name", "Bea Keeper");
        body.put("phone", "+123");
        body.put("avatar_url", "https://example.com/a.png");

        Profile profile = service.update(UID, body);

        assertThat(profile.fullName()).isEqualTo("Bea Keeper");
        assertThat(sqls).anySatisfy(sql -> {
            assertThat(sql).contains("UPDATE public.profiles");
            assertThat(sql).contains("WHERE id = CAST(:id AS uuid)");
            assertThat(sql).doesNotContain("role =");
        });
        assertThat(params.get("id")).isEqualTo(UUID.fromString(UID));
        assertThat(params.get("avatar_url")).isEqualTo("https://example.com/a.png");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private JdbcClient.StatementSpec fakeSpec(String sql) {
        sqls.add(sql);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        doAnswer(invocation -> {
            params.put(invocation.getArgument(0), invocation.getArgument(1));
            return spec;
        }).when(spec).param(anyString(), any());

        lenient().when(spec.update()).thenReturn(1);
        lenient().when(spec.query(any(RowMapper.class))).thenAnswer(invocation -> {
            RowMapper<Object> mapper = invocation.getArgument(0);
            JdbcClient.MappedQuerySpec<Object> mapped = mock(JdbcClient.MappedQuerySpec.class);
            when(mapped.list()).thenAnswer(ignored -> {
                List<Object> rows = new ArrayList<>();
                for (Map<String, Object> row : rowsFor(sql)) {
                    rows.add(mapper.mapRow(resultSet(row), 1));
                }
                return rows;
            });
            return mapped;
        });
        return spec;
    }

    private List<Map<String, Object>> rowsFor(String sql) {
        if (sql.contains("SELECT id, email")) {
            return List.of(profileRow());
        }
        if (sql.contains("UPDATE public.profiles")) {
            Map<String, Object> row = profileRow();
            row.put("full_name", params.getOrDefault("full_name", row.get("full_name")));
            row.put("phone", params.getOrDefault("phone", row.get("phone")));
            row.put("avatar_url", params.getOrDefault("avatar_url", row.get("avatar_url")));
            row.put("updated_at", OffsetDateTime.parse("2026-11-28T11:00:00Z"));
            return List.of(row);
        }
        return List.of();
    }

    private Map<String, Object> profileRow() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", UID);
        row.put("email", "bee@example.com");
        row.put("full_name", "Old Name");
        row.put("phone", null);
        row.put("avatar_url", null);
        row.put("role", "beekeeper");
        row.put("created_at", OffsetDateTime.parse("2026-11-28T10:00:00Z"));
        row.put("updated_at", OffsetDateTime.parse("2026-11-28T10:00:00Z"));
        return row;
    }

    private ResultSet resultSet(Map<String, Object> row) {
        return (ResultSet) Proxy.newProxyInstance(
                UserServiceTest.class.getClassLoader(),
                new Class<?>[] {ResultSet.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getObject".equals(name) || "getString".equals(name)) {
                        return args != null && args.length > 0 ? row.get(args[0]) : null;
                    }
                    if ("next".equals(name)) {
                        return true;
                    }
                    return null;
                });
    }
}
