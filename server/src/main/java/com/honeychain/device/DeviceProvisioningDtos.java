package com.honeychain.device;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Wire contract for ESP32 provisioning. Secrets appear only in device-facing
 * responses and are never returned by farmer-facing endpoints.
 */
public final class DeviceProvisioningDtos {
    private DeviceProvisioningDtos() {}

    private static final String UID_PATTERN = "^[A-Z0-9][A-Z0-9-]{2,39}$";

    public record BootstrapRequest(
            @NotBlank @Pattern(regexp = UID_PATTERN) String deviceUid,
            @NotBlank @Size(min = 16, max = 128) String activationSecret,
            @Size(max = 60) String model,
            @Size(max = 40) String firmwareVersion
    ) {}

    public record BootstrapResponse(
            String status,
            String displayLabel,
            String model,
            String setupToken,
            Instant expiresAt
    ) {}

    public record DiscoveredDevice(
            String displayLabel,
            String model,
            String status,
            Instant discoveredAt,
            Instant expiresAt
    ) {}

    public record DiscoveredResponse(List<DiscoveredDevice> devices) {}

    public record VerifyPinRequest(
            @NotBlank @Pattern(regexp = UID_PATTERN) String displayLabel,
            @NotBlank @Pattern(regexp = "^\\d{6}$") String pin
    ) {}

    public record VerifyPinResponse(
            String status,
            String displayLabel,
            Instant expiresAt,
            String message
    ) {}

    public record ClaimRequest(
            @NotBlank @Pattern(regexp = UID_PATTERN) String displayLabel,
            @NotNull UUID hiveId,
            @Size(max = 120) String deviceName
    ) {}

    public record ClaimResponse(
            String status,
            String displayLabel,
            String hiveName,
            String message
    ) {}

    public record StatusResponse(
            String status,
            String displayLabel,
            String deviceToken,
            Instant expiresAt,
            String message
    ) {}

    public record CredentialExchangeRequest(
            @NotBlank @Pattern(regexp = UID_PATTERN) String deviceUid
    ) {}

    public record CredentialExchangeResponse(
            String status,
            String deviceToken
    ) {}

    public record RotateResponse(
            String status,
            String message
    ) {}

    public record RevokeResponse(
            String status,
            String message
    ) {}
}
