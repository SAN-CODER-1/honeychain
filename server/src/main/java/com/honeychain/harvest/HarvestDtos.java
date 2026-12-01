package com.honeychain.harvest;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.UUID;

public final class HarvestDtos {
    private HarvestDtos() {}

    /** initialWeightKg is optional: if omitted, the device's latest recorded weight is used. */
    public record StartRequest(@NotNull UUID hiveId, @NotNull UUID deviceId, BigDecimal initialWeightKg) {}

    public record FinalWeightRequest(@NotNull BigDecimal finalWeightKg) {}

    public record ConfirmRequest(@NotNull BigDecimal confirmedQuantityKg, String correctionReason) {}

    public record ReasonRequest(String reason) {}
}
