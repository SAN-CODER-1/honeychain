package com.honeychain.telemetry;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class TelemetryDtos {
    private TelemetryDtos() {}

    public record SensorReading(
            long id,
            UUID deviceId,
            UUID hiveId,
            BigDecimal temperature,
            BigDecimal humidity,
            BigDecimal weightKg,
            Boolean doorOpen,
            Instant recordedAt,
            Instant receivedAt
    ) {}

    public record SensorAggregate(
            long id,
            UUID deviceId,
            UUID hiveId,
            Instant windowStart,
            Instant windowEnd,
            BigDecimal temperatureAvg,
            BigDecimal temperatureMin,
            BigDecimal temperatureMax,
            Integer temperatureSampleCount,
            BigDecimal humidityAvg,
            BigDecimal humidityMin,
            BigDecimal humidityMax,
            Integer humiditySampleCount,
            BigDecimal weightAvgKg,
            BigDecimal weightMinKg,
            BigDecimal weightMaxKg,
            Integer weightSampleCount,
            Integer doorOpenSampleCount,
            Boolean lastDoorOpen,
            Instant lastRecordedAt,
            Integer sampleCount,
            Instant calculatedAt
    ) {}

    public record DeviceHealth(
            long id,
            UUID deviceId,
            BigDecimal batteryVoltage,
            Integer wifiRssi,
            Integer batteryPercentage,
            Integer signalStrength,
            Long uptimeSeconds,
            String deviceStatus,
            Instant recordedAt,
            Instant receivedAt
    ) {}

    public record ReadingsResponse(List<SensorReading> readings) {}
    public record AggregatesResponse(List<SensorAggregate> aggregates) {}
    public record HealthResponse(List<DeviceHealth> health) {}
}
