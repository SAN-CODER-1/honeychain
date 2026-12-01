package com.honeychain.harvest;

import com.honeychain.harvest.HarvestDtos.*;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** Dashboard endpoints. Auth: Supabase JWT in the Authorization: Bearer header. */
@RestController
@RequestMapping("/api/harvest-sessions")
public class HarvestController {

    private final HarvestService service;

    public HarvestController(HarvestService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, UUID> start(@Valid @RequestBody StartRequest body, @AuthenticationPrincipal Jwt jwt) {
        return Map.of("id", service.start(body, jwt.getSubject()));
    }

    @PostMapping("/{id}/final-weight")
    public Map<String, BigDecimal> finalWeight(@PathVariable UUID id,
                                               @Valid @RequestBody FinalWeightRequest body,
                                               @AuthenticationPrincipal Jwt jwt) {
        return Map.of("estimated_harvest_kg", service.submitFinalWeight(id, body.finalWeightKg(), jwt.getSubject()));
    }

    @PostMapping("/{id}/confirm")
    public Map<String, Object> confirm(@PathVariable UUID id,
                                       @Valid @RequestBody ConfirmRequest body,
                                       @AuthenticationPrincipal Jwt jwt) {
        return service.confirm(id, body, jwt.getSubject());
    }

    @PostMapping("/{id}/reject")
    public Map<String, String> reject(@PathVariable UUID id, @RequestBody ReasonRequest body,
                                      @AuthenticationPrincipal Jwt jwt) {
        service.reject(id, body.reason(), jwt.getSubject());
        return Map.of("status", "rejected");
    }

    @PostMapping("/{id}/cancel")
    public Map<String, String> cancel(@PathVariable UUID id, @RequestBody(required = false) ReasonRequest body,
                                      @AuthenticationPrincipal Jwt jwt) {
        service.cancel(id, body == null ? null : body.reason(), jwt.getSubject());
        return Map.of("status", "cancelled");
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return service.get(id, jwt.getSubject());
    }
}
