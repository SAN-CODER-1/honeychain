package com.honeychain.harvest;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Request and response models for estimated honey-accumulation goals. */
public final class HarvestGoalDtos {
    private HarvestGoalDtos() {}

    /** baselineKg is optional; when omitted the current smoothed hive weight is used. */
    public record GoalUpsertRequest(
            @NotNull @DecimalMin(value = "0.001") BigDecimal targetKg,
            @DecimalMin(value = "0") BigDecimal baselineKg
    ) {}

    public record BaselineResetRequest(@DecimalMin(value = "0") BigDecimal baselineKg) {}

    public record GoalEventDto(
            int thresholdPercent,
            BigDecimal progressPercent,
            BigDecimal estimatedIncreaseKg,
            BigDecimal smoothedWeightKg,
            Instant notifiedAt
    ) {}

    /**
     * The estimate is advisory. Actual harvest quantity is only set by the farmer
     * during harvest-session confirmation.
     */
    public record GoalDto(
            UUID id,
            UUID hiveId,
            BigDecimal targetKg,
            BigDecimal baselineKg,
            Instant baselineRecordedAt,
            String status,
            BigDecimal smoothedWeightKg,
            Instant weightRecordedAt,
            String weightSource,
            Integer weightSampleCount,
            BigDecimal estimatedIncreaseKg,
            BigDecimal progressPercent,
            String state,
            String message,
            boolean harvestRecommended,
            boolean goalReached,
            UUID activeSessionId,
            Instant createdAt,
            Instant updatedAt
    ) {}

    public record ProgressResponse(GoalDto goal, List<GoalEventDto> notifications) {}

    public record StartHarvestResponse(
            UUID sessionId,
            UUID hiveId,
            UUID goalId,
            BigDecimal targetKg,
            BigDecimal baselineKg,
            BigDecimal smoothedWeightKg,
            BigDecimal estimatedIncreaseKg,
            BigDecimal progressPercent
    ) {}
}
