package com.honeychain.batch;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class BatchSnapshotServiceTest {

    @Test
    void decimalsNormalizeScaleAndStripTrailingZeros() {
        assertThat(BatchSnapshotService.decimalText(new BigDecimal("12.400"))).isEqualTo("12.4");
        assertThat(BatchSnapshotService.decimalText(new BigDecimal("2.500000"))).isEqualTo("2.5");
        assertThat(BatchSnapshotService.decimalText(BigDecimal.ZERO.setScale(4))).isEqualTo("0");
        assertThat(BatchSnapshotService.decimalText(new BigDecimal("-0.0001"))).isEqualTo("0");
        assertThat(BatchSnapshotService.decimalText(10.5d)).isEqualTo("10.5");
        assertThat(BatchSnapshotService.decimalText(null)).isNull();
    }

    @Test
    void timestampsNormalizeToUtcIsoInstant() {
        Instant instant = Instant.parse("2026-11-20T23:30:15.123456Z");
        String expected = "2026-11-20T23:30:15.123456Z";
        assertThat(BatchSnapshotService.instantText(instant)).isEqualTo(expected);
        assertThat(BatchSnapshotService.instantText(OffsetDateTime.ofInstant(instant, ZoneOffset.ofHours(5)))).isEqualTo(expected);
        assertThat(BatchSnapshotService.instantText(Timestamp.from(instant))).isEqualTo(expected);
        assertThat(BatchSnapshotService.instantText(instant.atOffset(ZoneOffset.UTC).toLocalDateTime())).isEqualTo(expected);
        assertThat(BatchSnapshotService.instantText(null)).isNull();
    }

    @Test
    void datesNormalizeTimestamptzToUtcCalendarDate() {
        Instant lateUtc = Instant.parse("2026-11-20T23:30:00Z");
        assertThat(BatchSnapshotService.dateText(LocalDate.parse("2026-11-20"))).isEqualTo("2026-11-20");
        assertThat(BatchSnapshotService.dateText(Timestamp.from(lateUtc))).isEqualTo("2026-11-20");
        assertThat(BatchSnapshotService.dateText(lateUtc.atOffset(ZoneOffset.ofHours(-8)))).isEqualTo("2026-11-20");
        assertThat(BatchSnapshotService.dateText(lateUtc)).isEqualTo("2026-11-20");
        assertThat(BatchSnapshotService.dateText(null)).isNull();
    }
}
