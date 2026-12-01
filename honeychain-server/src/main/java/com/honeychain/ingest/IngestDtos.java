package com.honeychain.ingest;

import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;
import java.time.Instant;

public final class IngestDtos {
    private IngestDtos() {}

    public record ReadingRequest(
            @NotBlank String deviceCode,
            BigDecimal temperature,
            BigDecimal humidity,
            BigDecimal weightKg,
            Boolean doorOpen,
            Instant recordedAt,
            String messageId,
            Long sequence) {}

    public record HealthRequest(
            @NotBlank String deviceCode,
            BigDecimal batteryVoltage,
            Integer wifiRssi,
            Integer batteryPercentage,
            Integer signalStrength,
            Long uptimeSeconds,
            String deviceStatus,
            Instant recordedAt) {}
}
