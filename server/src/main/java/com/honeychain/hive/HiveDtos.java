package com.honeychain.hive;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Read models for the hive REST API. JSON keys use snake_case (global Jackson config). */
public final class HiveDtos {
    private HiveDtos() {}

    public record Reading(
            Instant recordedAt,
            BigDecimal temperature,
            BigDecimal humidity,
            BigDecimal weight,
            Boolean doorOpen,
            String source
    ) {}

    public record TelemetryPoint(
            Instant recordedAt,
            BigDecimal temperature,
            BigDecimal humidity,
            BigDecimal weight,
            BigDecimal sampleCount,
            String source
    ) {}

    public record Hive(
            UUID id,
            String hiveCode,
            String name,
            UUID apiaryId,
            String apiaryName,
            String status,
            String location,
            LocalDate installedAt,
            UUID deviceId,
            String deviceStatus,
            Instant lastSeenAt,
            Instant lastHeartbeatAt,
            Instant lastTelemetryAt,
            Reading latestReading,
            boolean isSample
    ) {}

    public record Opening(
            UUID id,
            UUID hiveId,
            String reason,
            Instant openedAt,
            Instant closedAt,
            BigDecimal durationMinutes
    ) {}

    public record Summary(
            BigDecimal totalApiaries,
            BigDecimal totalHives,
            BigDecimal healthyHives,
            BigDecimal warningHives,
            BigDecimal criticalHives,
            BigDecimal devicesTotal,
            BigDecimal devicesActive,
            BigDecimal staleHives
    ) {}

    public record Telemetry(
            UUID hiveId,
            List<TelemetryPoint> points,
            boolean truncated
    ) {}

    public record Openings(List<Opening> openings) {}

    /** Compatibility shape for the pre-existing GET /api/hives/{id}/latest endpoint. */
    public record LatestCompat(
            Reading latestReading,
            @JsonProperty("last_24h_10min_aggregates") List<TelemetryPoint> last24h10minAggregates
    ) {}

    public record Observation(
            UUID id,
            UUID hiveId,
            String observationType,
            Integer beeCount,
            Boolean queenDetected,
            BigDecimal confidence,
            String modelVersion,
            boolean advisory,
            Instant observedAt,
            boolean isSample
    ) {}

    public record Observations(List<Observation> observations) {}

    public record WeightState(
            UUID hiveId,
            BigDecimal maxCapacityKg,
            BigDecimal currentWeightKg,
            BigDecimal baselineWeightKg,
            BigDecimal harvestedWeightKg,
            Instant weightUpdatedAt,
            String weightSource
    ) {}

    public record RecalibrateWeightRequest(
            @jakarta.validation.constraints.NotNull
            @jakarta.validation.constraints.DecimalMin(value = "0")
            BigDecimal weightKg,
            String reason
    ) {}

    public record CreateRequest(
            @jakarta.validation.constraints.NotNull UUID apiaryId,
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(max = 64) String hiveCode,
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(max = 120) String name,
            @jakarta.validation.constraints.Pattern(regexp = "healthy|warning|critical|inactive|maintenance")
            String status,
            @jakarta.validation.constraints.Size(max = 80) String hiveType,
            LocalDate installationDate,
            @jakarta.validation.constraints.Size(max = 2000) String notes,
            @jakarta.validation.constraints.DecimalMin(value = "0.01") BigDecimal maxCapacityKg
    ) {}
}
