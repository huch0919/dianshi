package com.dianshi.common.time;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

class PeriodsTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Test
    void resolvesNaturalMonthByBusinessZone() {
        Instant utcNewYear = Instant.parse("2026-01-31T16:00:00Z");

        assertThat(Periods.monthOf(utcNewYear, SHANGHAI)).isEqualTo(YearMonth.of(2026, 2));
        assertThat(Periods.monthOf(utcNewYear, ZoneId.of("UTC"))).isEqualTo(YearMonth.of(2026, 1));
    }

    @Test
    void monthRangeIsHalfOpen() {
        YearMonth february = YearMonth.of(2026, 2);

        assertThat(Periods.startOfMonth(february, SHANGHAI)).isEqualTo(Instant.parse("2026-01-31T16:00:00Z"));
        assertThat(Periods.startOfNextMonth(february, SHANGHAI)).isEqualTo(Instant.parse("2026-02-28T16:00:00Z"));
        assertThat(Periods.contains(Instant.parse("2026-01-31T16:00:00Z"), february, SHANGHAI)).isTrue();
        assertThat(Periods.contains(Instant.parse("2026-02-28T16:00:00Z"), february, SHANGHAI)).isFalse();
    }

    @Test
    void januaryMonthOfUtcTimestamp() {
        assertThat(Periods.monthOf(Instant.parse("2026-01-01T00:00:00Z"), SHANGHAI))
                .isEqualTo(YearMonth.of(2026, 1));
    }
}
