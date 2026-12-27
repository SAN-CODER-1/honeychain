package com.honeychain.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.honeychain.batch.BatchDtos.BatchList;
import com.honeychain.batch.BatchDtos.BatchSummary;
import com.honeychain.batch.BatchService;
import com.honeychain.hive.HiveDtos.Hive;
import com.honeychain.hive.HiveDtos.Reading;
import com.honeychain.hive.HiveService;
import com.honeychain.notification.NotificationDtos.NotificationItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

class NotificationServiceTest {

    private static final String UID = "11111111-1111-4111-8111-111111111111";
    private static final UUID HIVE_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID SAMPLE_HIVE_ID = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID BATCH_ID = UUID.fromString("44444444-4444-4444-8444-444444444444");
    private static final UUID SAMPLE_BATCH_ID = UUID.fromString("55555555-5555-4555-8555-555555555555");
    private static final Instant NOW = Instant.parse("2026-12-27T10:00:00Z");

    private HiveService hives;
    private BatchService batches;
    private List<Map<String, Object>> goalRows;
    private NotificationService service;

    @BeforeEach
    void setUp() {
        hives = mock(HiveService.class);
        batches = mock(BatchService.class);
        goalRows = new ArrayList<>();
        JdbcClient jdbc = fakeJdbc();

        service = new NotificationService(jdbc, hives, batches);
    }

    @Test
    void derivesNotificationsFromOwnedHivesAndBatchesAndSkipsSamples() {
        when(hives.list(UID)).thenReturn(List.of(
                hive(HIVE_ID, "HIVE-001", "critical", "disconnected", null, false, NOW),
                hive(SAMPLE_HIVE_ID, "SAMPLE-001", "critical", "disconnected", null, true, NOW)
        ));
        when(batches.list(UID)).thenReturn(new BatchList(List.of(
                batch(BATCH_ID, "BATCH-001", "pending", false, NOW),
                batch(SAMPLE_BATCH_ID, "SAMPLE-BATCH", "failed", true, NOW)
        )));

        List<NotificationItem> items = service.list(UID).notifications();

        assertThat(items).extracting(NotificationItem::id).containsExactlyInAnyOrder(
                "hive-status:" + HIVE_ID + ":critical",
                "device-status:" + HIVE_ID + ":disconnected:" + NOW.getEpochSecond(),
                "batch-proof:" + BATCH_ID + ":pending:" + NOW.toEpochMilli()
        );
        assertThat(items).noneMatch(item -> item.id().contains(SAMPLE_HIVE_ID.toString()));
        assertThat(items).noneMatch(item -> item.id().contains(SAMPLE_BATCH_ID.toString()));
        // Critical hive alert sorts before warning/info entries.
        assertThat(items.get(0).severity()).isEqualTo("critical");
    }

    @Test
    void mapsPersistedHarvestGoalEventsIncludingThresholdAndHiveLink() {
        UUID hiveId = HIVE_ID;
        Map<String, Object> row95 = new LinkedHashMap<>();
        row95.put("id", 7L);
        row95.put("threshold_percent", 95);
        row95.put("progress_percent", new BigDecimal("96.00"));
        row95.put("estimated_increase_kg", new BigDecimal("9.600"));
        row95.put("smoothed_weight_kg", new BigDecimal("34.600"));
        row95.put("notified_at", NOW);
        row95.put("target_kg", new BigDecimal("10.000"));
        row95.put("hive_id", hiveId);
        row95.put("hive_code", "HIVE-001");
        goalRows.add(row95);

        Map<String, Object> row100 = new LinkedHashMap<>(row95);
        row100.put("id", 8L);
        row100.put("threshold_percent", 100);
        row100.put("progress_percent", new BigDecimal("100.40"));
        row100.put("notified_at", NOW.plusSeconds(30));
        goalRows.add(row100);

        when(hives.list(UID)).thenReturn(List.of());
        when(batches.list(UID)).thenReturn(new BatchList(List.of()));

        List<NotificationItem> items = service.list(UID).notifications();

        assertThat(items).hasSize(2);
        NotificationItem preparing = items.get(0);
        assertThat(preparing.id()).isEqualTo("harvest-goal:7");
        assertThat(preparing.type()).isEqualTo("harvest_goal");
        assertThat(preparing.severity()).isEqualTo("warning");
        assertThat(preparing.title()).contains("95%");
        assertThat(preparing.actionUrl()).isEqualTo("/hives/" + hiveId);
        assertThat(preparing.createdAt()).isEqualTo(NOW);

        NotificationItem reached = items.get(1);
        assertThat(reached.id()).isEqualTo("harvest-goal:8");
        assertThat(reached.severity()).isEqualTo("success");
        assertThat(reached.title()).contains("harvest goal reached");
        assertThat(reached.createdAt()).isEqualTo(NOW.plusSeconds(30));
    }

    @Test
    void reportsFailedProofAsCriticalWarningForOwner() {
        when(hives.list(UID)).thenReturn(List.of(
                hive(HIVE_ID, "HIVE-001", "warning", "stale", NOW.minusSeconds(3600), false, NOW)
        ));
        when(batches.list(UID)).thenReturn(new BatchList(List.of(
                batch(BATCH_ID, "BATCH-001", "mismatch", false, NOW)
        )));

        List<NotificationItem> items = service.list(UID).notifications();

        assertThat(items).anyMatch(item ->
                item.id().startsWith("device-status:") && item.severity().equals("warning"));
        assertThat(items).anyMatch(item ->
                item.id().startsWith("batch-proof:") && item.severity().equals("critical")
                        && item.message().toLowerCase().contains("does not match"));
    }

    @Test
    void returnsEmptyFeedWhenUserHasNoOwnedRecords() {
        when(hives.list(UID)).thenReturn(List.of());
        when(batches.list(UID)).thenReturn(new BatchList(List.of()));

        assertThat(service.list(UID).notifications()).isEmpty();
    }

    private static Hive hive(UUID id, String code, String status, String deviceStatus,
                             Instant lastSeen, boolean sample, Instant readingAt) {
        Reading reading = new Reading(readingAt, new BigDecimal("34.2"), new BigDecimal("55.0"),
                new BigDecimal("28.4"), false, "raw");
        return new Hive(id, code, "Hive " + code, UUID.randomUUID(), "Apiary", status, "Field",
                LocalDate.of(2026, 1, 1), UUID.randomUUID(), deviceStatus, lastSeen, lastSeen, lastSeen,
                reading, sample);
    }

    private static BatchSummary batch(UUID id, String code, String blockchainStatus, boolean sample, Instant updated) {
        return new BatchSummary(id, code, UUID.randomUUID(), "active", new BigDecimal("4.5"),
                NOW.minusSeconds(86400), updated, sample, HIVE_ID, "HIVE-001",
                LocalDate.of(2026, 12, 20), "pending", blockchainStatus, "available");
    }

    @SuppressWarnings("unchecked")
    private JdbcClient fakeJdbc() {
        JdbcClient jdbc = mock(JdbcClient.class);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        doAnswer(invocation -> spec).when(spec).param(anyString(), any());
        JdbcClient.ResultQuerySpec result = mock(JdbcClient.ResultQuerySpec.class);
        when(result.listOfRows()).thenAnswer(invocation -> goalRows);
        when(spec.query()).thenReturn(result);
        when(jdbc.sql(anyString())).thenReturn(spec);
        return jdbc;
    }
}
