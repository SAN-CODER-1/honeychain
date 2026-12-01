package com.honeychain.telemetry;

import com.honeychain.common.CurrentUser;
import com.honeychain.telemetry.TelemetryDtos.AggregatesResponse;
import com.honeychain.telemetry.TelemetryDtos.HealthResponse;
import com.honeychain.telemetry.TelemetryDtos.ReadingsResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/telemetry")
public class TelemetryController {

    private final TelemetryService service;

    public TelemetryController(TelemetryService service) {
        this.service = service;
    }

    @GetMapping("/readings")
    public ReadingsResponse readings(@RequestParam UUID hiveId,
                                     @RequestParam(required = false) Instant from,
                                     @RequestParam(required = false) Instant to,
                                     @RequestParam(defaultValue = "500") int limit,
                                     @AuthenticationPrincipal Jwt jwt) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(24, ChronoUnit.HOURS) : from;
        return new ReadingsResponse(service.readings(hiveId, CurrentUser.id(jwt), start, end, limit));
    }

    @GetMapping("/aggregates")
    public AggregatesResponse aggregates(@RequestParam UUID hiveId,
                                         @RequestParam(required = false) Instant from,
                                         @RequestParam(required = false) Instant to,
                                         @RequestParam(defaultValue = "500") int limit,
                                         @AuthenticationPrincipal Jwt jwt) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(7, ChronoUnit.DAYS) : from;
        return new AggregatesResponse(service.aggregates(hiveId, CurrentUser.id(jwt), start, end, limit));
    }

    @GetMapping("/health")
    public HealthResponse health(@RequestParam UUID deviceId,
                                 @RequestParam(required = false) Instant from,
                                 @RequestParam(required = false) Instant to,
                                 @RequestParam(defaultValue = "500") int limit,
                                 @AuthenticationPrincipal Jwt jwt) {
        Instant end = to == null ? Instant.now() : to;
        Instant start = from == null ? end.minus(7, ChronoUnit.DAYS) : from;
        return new HealthResponse(service.health(deviceId, CurrentUser.id(jwt), start, end, limit));
    }
}
