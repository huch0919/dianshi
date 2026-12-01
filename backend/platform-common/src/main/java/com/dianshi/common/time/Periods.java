package com.dianshi.common.time;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Objects;

/**
 * 自然月区间计算。内部一律使用 Instant（UTC），仅在按业务时区切分自然月时使用 ZoneId。
 */
public final class Periods {

    private Periods() {
    }

    public static YearMonth monthOf(Instant instant, ZoneId zone) {
        Objects.requireNonNull(instant, "instant");
        Objects.requireNonNull(zone, "zone");
        return YearMonth.from(instant.atZone(zone));
    }

    public static Instant startOfMonth(YearMonth month, ZoneId zone) {
        Objects.requireNonNull(month, "month");
        Objects.requireNonNull(zone, "zone");
        return month.atDay(1).atStartOfDay(zone).toInstant();
    }

    public static Instant startOfNextMonth(YearMonth month, ZoneId zone) {
        Objects.requireNonNull(month, "month");
        Objects.requireNonNull(zone, "zone");
        return month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant();
    }

    /**
     * 左闭右开区间 [startOfMonth, startOfNextMonth)。
     */
    public static boolean contains(Instant instant, YearMonth month, ZoneId zone) {
        Objects.requireNonNull(instant, "instant");
        Instant start = startOfMonth(month, zone);
        Instant end = startOfNextMonth(month, zone);
        return !instant.isBefore(start) && instant.isBefore(end);
    }
}
