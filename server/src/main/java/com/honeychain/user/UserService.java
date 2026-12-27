package com.honeychain.user;

import com.honeychain.user.UserDtos.Profile;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Profile reads and self-updates. Ownership is enforced by scoping every query to the JWT subject.
 * Role, id, and email are never accepted from request bodies.
 */
@Service
@Transactional(readOnly = true)
public class UserService {

    static final Set<String> ALLOWED_UPDATE_FIELDS = Set.of("full_name", "phone", "avatar_url");
    static final int MAX_NAME_LENGTH = 120;
    static final int MAX_PHONE_LENGTH = 40;
    static final int MAX_AVATAR_URL_LENGTH = 2048;

    static final String INSERT_PROFILE_SQL = """
            INSERT INTO public.profiles (id, email, role)
            SELECT CAST(:id AS uuid),
                   COALESCE(:email, (SELECT email FROM auth.users WHERE id = CAST(:id AS uuid))),
                   'beekeeper'
            WHERE EXISTS (SELECT 1 FROM auth.users WHERE id = CAST(:id AS uuid))
            ON CONFLICT (id) DO NOTHING
            """;

    static final String SELECT_PROFILE_SQL = """
            SELECT id, email, full_name, phone, avatar_url, role, created_at, updated_at
            FROM public.profiles
            WHERE id = CAST(:id AS uuid)
            """;

    static final String UPDATE_PROFILE_SQL = """
            UPDATE public.profiles
            SET full_name = :full_name,
                phone = :phone,
                avatar_url = :avatar_url,
                updated_at = now()
            WHERE id = CAST(:id AS uuid)
            RETURNING id, email, full_name, phone, avatar_url, role, created_at, updated_at
            """;

    static final RowMapper<Profile> PROFILE_MAPPER = (rs, rowNum) -> new Profile(
            uuid(rs.getString("id")),
            rs.getString("email"),
            rs.getString("full_name"),
            rs.getString("phone"),
            rs.getString("avatar_url"),
            rs.getString("role"),
            instant(rs, "created_at"),
            instant(rs, "updated_at")
    );

    private final JdbcClient jdbc;

    public UserService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public Profile me(String uid, String emailClaim) {
        UUID userId = parseUid(uid);
        jdbc.sql(INSERT_PROFILE_SQL)
                .param("id", userId)
                .param("email", normalizeEmail(emailClaim))
                .update();
        return jdbc.sql(SELECT_PROFILE_SQL)
                .param("id", userId)
                .query(PROFILE_MAPPER).list().stream()
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                        "Profile could not be loaded"));
    }

    /** True only when the JWT subject has an existing profile with role {@code admin}. */
    public boolean isAdmin(String uid) {
        UUID userId = parseUid(uid);
        return jdbc.sql("SELECT role FROM public.profiles WHERE id = :id")
                .param("id", userId)
                .query(String.class)
                .list()
                .stream()
                .anyMatch(role -> role != null && "admin".equalsIgnoreCase(role.trim()));
    }

    @Transactional
    public Profile update(String uid, Map<String, Object> body) {
        UUID userId = parseUid(uid);
        validateUpdateBody(body);
        Profile current = me(uid, null);

        String fullName = body.containsKey("full_name") ? normalizeOptionalText(body.get("full_name"), "full_name", MAX_NAME_LENGTH) : current.fullName();
        String phone = body.containsKey("phone") ? normalizeOptionalText(body.get("phone"), "phone", MAX_PHONE_LENGTH) : current.phone();
        String avatarUrl = body.containsKey("avatar_url") ? normalizeAvatarUrl(body.get("avatar_url")) : current.avatarUrl();

        return jdbc.sql(UPDATE_PROFILE_SQL)
                .param("full_name", fullName)
                .param("phone", phone)
                .param("avatar_url", avatarUrl)
                .param("id", userId)
                .query(PROFILE_MAPPER).list().stream()
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Profile not found"));
    }

    static void validateUpdateBody(Map<String, Object> body) {
        if (body == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required");
        }
        for (String key : body.keySet()) {
            if ("id".equals(key) || "email".equals(key) || "role".equals(key)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, key + " cannot be changed");
            }
            if (!ALLOWED_UPDATE_FIELDS.contains(key)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown field: " + key);
            }
        }
    }

    static String normalizeOptionalText(Object value, String name, int maxLength) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, name + " must be a string");
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > maxLength) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    name + " must be at most " + maxLength + " characters");
        }
        return trimmed;
    }

    static String normalizeAvatarUrl(Object value) {
        String avatarUrl = normalizeOptionalText(value, "avatar_url", MAX_AVATAR_URL_LENGTH);
        if (avatarUrl == null) {
            return null;
        }
        String lower = avatarUrl.toLowerCase();
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "avatar_url must be an http(s) URL");
        }
        return avatarUrl;
    }

    private static String normalizeEmail(String emailClaim) {
        if (emailClaim == null) {
            return null;
        }
        String trimmed = emailClaim.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static UUID parseUid(String uid) {
        try {
            return UUID.fromString(uid);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
    }

    private static UUID uuid(String value) {
        return value == null ? null : UUID.fromString(value);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
