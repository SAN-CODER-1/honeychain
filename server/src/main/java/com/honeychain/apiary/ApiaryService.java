package com.honeychain.apiary;

import com.fasterxml.jackson.core.type.TypeReference;
import com.honeychain.apiary.ApiaryDtos.Apiary;
import com.honeychain.apiary.ApiaryDtos.UpsertRequest;
import com.honeychain.cache.CacheService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional(readOnly = true)
public class ApiaryService {

    static final RowMapper<Apiary> MAPPER = (rs, rowNum) -> new Apiary(
            uuid(rs.getString("id")),
            rs.getString("name"),
            rs.getString("description"),
            rs.getString("location"),
            rs.getString("address"),
            rs.getString("city"),
            rs.getString("state"),
            rs.getString("country"),
            rs.getBigDecimal("latitude"),
            rs.getBigDecimal("longitude"),
            uuid(rs.getString("created_by")),
            instant(rs, "created_at"),
            instant(rs, "updated_at")
    );

    private static final Duration LIST_TTL = Duration.ofSeconds(60);
    private static final Duration DETAIL_TTL = Duration.ofSeconds(60);

    private final JdbcClient jdbc;
    private final CacheService cache;

    public ApiaryService(JdbcClient jdbc) {
        this(jdbc, CacheService.disabled());
    }

    @Autowired
    public ApiaryService(JdbcClient jdbc, CacheService cache) {
        this.jdbc = jdbc;
        this.cache = cache;
    }

    public List<Apiary> list(UUID userId) {
        return cache.getOrLoad(userId.toString(), "apiaries:list", LIST_TTL,
                new TypeReference<List<Apiary>>() {},
                () -> jdbc.sql("""
                        SELECT id, name, description, location, address, city, state, country,
                               latitude, longitude, created_by, created_at, updated_at
                        FROM public.apiaries
                        WHERE created_by = :uid
                        ORDER BY created_at DESC, name
                        """)
                        .param("uid", userId)
                        .query(MAPPER).list());
    }

    public Apiary get(UUID id, UUID userId) {
        return cache.getOrLoad(userId.toString(), "apiaries:" + id, DETAIL_TTL,
                new TypeReference<Apiary>() {},
                () -> jdbc.sql("""
                        SELECT id, name, description, location, address, city, state, country,
                               latitude, longitude, created_by, created_at, updated_at
                        FROM public.apiaries
                        WHERE id = :id AND created_by = :uid
                        """)
                        .param("id", id).param("uid", userId)
                        .query(MAPPER).list().stream().findFirst()
                        .orElseThrow(ApiaryService::notFound));
    }

    @Transactional
    public Apiary create(UpsertRequest req, UUID userId) {
        UUID id = jdbc.sql("""
                INSERT INTO public.apiaries
                    (name, description, location, address, city, state, country, latitude, longitude, created_by)
                VALUES (:name, :description, :location, :address, :city, :state, COALESCE(:country, 'India'),
                        :latitude, :longitude, :uid)
                RETURNING id
                """)
                .param("name", req.name().trim())
                .param("description", blankToNull(req.description()))
                .param("location", blankToNull(req.location()))
                .param("address", blankToNull(req.address()))
                .param("city", blankToNull(req.city()))
                .param("state", blankToNull(req.state()))
                .param("country", blankToNull(req.country()))
                .param("latitude", req.latitude())
                .param("longitude", req.longitude())
                .param("uid", userId)
                .query(UUID.class).single();
        cache.bump(userId.toString());
        return get(id, userId);
    }

    @Transactional
    public Apiary update(UUID id, UpsertRequest req, UUID userId) {
        int updated = jdbc.sql("""
                UPDATE public.apiaries
                SET name = :name,
                    description = :description,
                    location = :location,
                    address = :address,
                    city = :city,
                    state = :state,
                    country = COALESCE(:country, country),
                    latitude = :latitude,
                    longitude = :longitude,
                    updated_at = now()
                WHERE id = :id AND created_by = :uid
                """)
                .param("id", id).param("uid", userId)
                .param("name", req.name().trim())
                .param("description", blankToNull(req.description()))
                .param("location", blankToNull(req.location()))
                .param("address", blankToNull(req.address()))
                .param("city", blankToNull(req.city()))
                .param("state", blankToNull(req.state()))
                .param("country", blankToNull(req.country()))
                .param("latitude", req.latitude())
                .param("longitude", req.longitude())
                .update();
        if (updated == 0) throw notFound();
        cache.bump(userId.toString());
        return get(id, userId);
    }

    private static String blankToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static UUID uuid(String value) {
        return value == null ? null : UUID.fromString(value);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Apiary not found");
    }
}
