package com.honeychain.harvest;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HarvestGoalServiceTest {

    private final UUID sessionId = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Test
    void progressUsesSmoothedWeightMinusBaseline() {
        BigDecimal increase = new BigDecimal("34.600").subtract(new BigDecimal("25.000"));

        BigDecimal progress = HarvestGoalService.progressPercent(increase, new BigDecimal("10"));

        assertThat(progress).isEqualByComparingTo("96.0");
        assertThat(HarvestGoalService.isPreparationRecommended(progress)).isTrue();
        assertThat(HarvestGoalService.isReached(progress)).isFalse();
    }

    @Test
    void thresholdStatesFollowTheFarmerWorkflow() {
        BigDecimal preparing = new BigDecimal("96.0");
        BigDecimal reached = new BigDecimal("100.0");

        assertThat(HarvestGoalService.stateFor(true, null, preparing))
                .isEqualTo("harvest_preparation_recommended");
        assertThat(HarvestGoalService.stateFor(true, null, reached)).isEqualTo("goal_reached");
        assertThat(HarvestGoalService.stateFor(true, sessionId, reached)).isEqualTo("harvest_in_progress");
        assertThat(HarvestGoalService.stateFor(false, null, null)).isEqualTo("waiting_for_weight");
    }

    @Test
    void messagesAreExplicitAboutEstimatedPreparation() {
        assertThat(HarvestGoalService.messageFor("harvest_preparation_recommended", false))
                .contains("Harvest preparation recommended", "inspect the hive");
        assertThat(HarvestGoalService.messageFor("goal_reached", true))
                .contains("Goal reached", "start harvesting");
        assertThat(HarvestGoalService.messageFor("completed", true))
                .contains("Reset the baseline");
    }

    @Test
    void invalidTargetsDoNotProduceProgress() {
        assertThat(HarvestGoalService.progressPercent(new BigDecimal("9.6"), BigDecimal.ZERO)).isNull();
        assertThat(HarvestGoalService.progressPercent(null, new BigDecimal("10"))).isNull();
    }

    @Test
    void everyGoalQueryIsScopedToTheOwningApiary() {
        assertThat(HarvestGoalService.OWNED_HIVE_SQL).contains(HarvestGoalService.OWNER_FILTER);
        assertThat(HarvestGoalService.ACTIVE_GOAL_SQL).contains(HarvestGoalService.OWNER_FILTER);
        assertThat(HarvestGoalService.AGGREGATE_WEIGHT_SQL)
                .contains(HarvestGoalService.OWNER_FILTER)
                .contains("SELECT max(r.recorded_at) FROM public.sensor_readings r WHERE r.hive_id = h.id")
                .contains("max(s2.window_start) - interval '30 minutes'");
        assertThat(HarvestGoalService.RAW_WEIGHT_SQL).contains(HarvestGoalService.OWNER_FILTER);
        assertThat(HarvestGoalService.ACTIVE_SESSION_SQL).contains(HarvestGoalService.OWNER_FILTER);
        assertThat(HarvestGoalService.DEVICE_SQL).contains(HarvestGoalService.OWNER_FILTER);
        assertThat(HarvestGoalService.NOTIFICATIONS_SQL).contains(HarvestGoalService.OWNER_FILTER);
    }

    @Test
    void thresholdEventsAreDeduplicatedPerGoalAndThreshold() {
        assertThat(HarvestGoalService.THRESHOLD_EVENT_SQL)
                .contains("INSERT INTO public.hive_harvest_goal_events")
                .contains("ON CONFLICT (goal_id, threshold_percent) DO NOTHING");
    }

    @Test
    void completedGoalIsScopedToTheConfirmedSession() {
        assertThat(HarvestGoalService.COMPLETE_GOAL_FOR_SESSION_SQL)
                .contains("SELECT goal_id FROM public.harvest_sessions")
                .contains("status = 'active'")
                .contains("id IS NOT NULL");
    }
}
