package com.honeychain.device;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.UUID;

public final class DeviceDtos {
    private DeviceDtos() {}

    public record Device(
            UUID id,
            String deviceCode,
            UUID hiveId,
            String hiveName,
            String deviceName,
            String status,
            Instant lastSeenAt,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record CreateRequest(
            @NotBlank @Size(max = 120) String deviceCode,
            @NotNull UUID hiveId,
            @Size(max = 120) String deviceName,
            @Size(max = 32) String status
    ) {}

    public record UpdateRequest(
            @Size(max = 120) String deviceName,
            @Size(max = 32) String status
    ) {}
}
