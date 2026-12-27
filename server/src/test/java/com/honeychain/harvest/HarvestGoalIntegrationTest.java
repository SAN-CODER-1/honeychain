package com.honeychain.harvest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.honeychain.harvest.HarvestGoalDtos.GoalUpsertRequest;
import com.honeychain.harvest.HarvestGoalDtos.ProgressResponse;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * Real-database proof that goal writes execute as DML. The whole test rolls
 * back, so no goal or notification is left behind.
 */
@SpringBootTest
@Tag("integration")
@Transactional
class HarvestGoalIntegrationTest {

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private HarvestGoalService service;

    @Test
    void goalUpsertPersistsThroughInsertUpdateAndNotificationWrites() {
        Map<String, Object> ownedHive = jdbc.sql("""
                SELECT a.created_by AS owner_id, h.id AS hive_id
                FROM public.hives h
                JOIN public.apiaries a ON a.id = h.apiary_id
                WHERE a.created_by IS NOT NULL
                  AND EXISTS (
                      SELECT 1 FROM public.sensor_10min_aggregates sa
                      WHERE sa.hive_id = h.id AND sa.weight_avg_kg >= 9.5
                  )
                ORDER BY h.id
                LIMIT 1
                """)
                .query().listOfRows().stream().findFirst().orElse(null);
        assumeTrue(ownedHive != null, "No owned hive available for integration test");

        UUID ownerId = (UUID) ownedHive.get("owner_id");
        UUID hiveId = (UUID) ownedHive.get("hive_id");
        String uid = ownerId.toString();

        ProgressResponse created = service.upsert(
                hiveId, new GoalUpsertRequest(new BigDecimal("10"), new BigDecimal("25")), uid);

        assertThat(created.goal()).isNotNull();
        assertThat(created.goal().targetKg()).isEqualByComparingTo("10");
        assertThat(created.goal().baselineKg()).isEqualByComparingTo("25");
        assertThat(created.notifications()).extracting("thresholdPercent").containsExactlyInAnyOrder(95, 100);

        ProgressResponse updated = service.upsert(
                hiveId, new GoalUpsertRequest(new BigDecimal("12"), new BigDecimal("25")), uid);

        assertThat(updated.goal()).isNotNull();
        assertThat(updated.goal().id()).isEqualTo(created.goal().id());
        assertThat(updated.goal().targetKg()).isEqualByComparingTo("12");
    }
}
