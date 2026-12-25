package com.honeychain.hive;

import com.honeychain.hive.HiveDtos;
import com.honeychain.hive.HiveDtos.Hive;
import com.honeychain.hive.HiveDtos.LatestCompat;
import com.honeychain.hive.HiveDtos.Observations;
import com.honeychain.hive.HiveDtos.Openings;
import com.honeychain.hive.HiveDtos.Summary;
import com.honeychain.hive.HiveDtos.Telemetry;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Dashboard hive reads. Auth: Supabase JWT in the Authorization: Bearer header. */
@RestController
@RequestMapping("/api/hives")
public class HiveController {

    private final HiveService service;

    public HiveController(HiveService service) {
        this.service = service;
    }

    @GetMapping
    public Map<String, Object> list(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("hives", service.list(subject(jwt)));
    }

    @PostMapping
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.CREATED)
    public Hive create(@Valid @RequestBody HiveDtos.CreateRequest body,
                       @AuthenticationPrincipal Jwt jwt) {
        return service.create(body, subject(jwt));
    }

    @GetMapping("/summary")
    public Summary summary(@AuthenticationPrincipal Jwt jwt) {
        return service.summary(subject(jwt));
    }

    @GetMapping("/{id}")
    public Hive get(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return service.get(id, subject(jwt));
    }

    @GetMapping("/{id}/telemetry")
    public Telemetry telemetry(@PathVariable UUID id,
                               @RequestParam(required = false) String from,
                               @RequestParam(required = false) String to,
                               @RequestParam(required = false) String limit,
                               @AuthenticationPrincipal Jwt jwt) {
        Instant now = Instant.now();
        Instant fromInstant = parseInstant(from, "from", now.minus(7, ChronoUnit.DAYS));
        Instant toInstant = parseInstant(to, "to", now);
        if (fromInstant.isAfter(toInstant)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "from must not be after to");
        }
        int effectiveLimit = parseLimit(limit, HiveService.DEFAULT_TELEMETRY_LIMIT);
        return service.telemetry(id, subject(jwt), fromInstant, toInstant, effectiveLimit);
    }

    @GetMapping("/{id}/openings")
    public Openings openings(@PathVariable UUID id,
                             @RequestParam(required = false) String limit,
                             @AuthenticationPrincipal Jwt jwt) {
        return service.openings(id, subject(jwt), parseLimit(limit, HiveService.DEFAULT_OPENINGS_LIMIT));
    }

    /** Compatibility alias: existing clients keep the latest reading plus 24h aggregate list. */
    @GetMapping("/{id}/latest")
    public LatestCompat latest(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return service.latest(id, subject(jwt));
    }

    @GetMapping("/{id}/observations")
    public Observations observations(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return service.observations(id, subject(jwt));
    }

    @GetMapping("/{id}/weight")
    public HiveDtos.WeightState weight(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return service.weightState(id, subject(jwt));
    }

    @PostMapping("/{id}/weight/recalibrate")
    public HiveDtos.WeightState recalibrate(@PathVariable UUID id,
                                            @Valid @RequestBody HiveDtos.RecalibrateWeightRequest body,
                                            @AuthenticationPrincipal Jwt jwt) {
        return service.recalibrateWeight(id, body.weightKg(), body.reason(), subject(jwt));
    }

    private static String subject(Jwt jwt) {
        if (jwt == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return jwt.getSubject();
    }

    private static Instant parseInstant(String value, String name, Instant fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ignored) {
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        name + " must be an ISO-8601 instant");
            }
        }
    }

    private static int parseLimit(String value, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return HiveService.clampLimit(Integer.parseInt(value));
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit must be an integer");
        }
    }
}
