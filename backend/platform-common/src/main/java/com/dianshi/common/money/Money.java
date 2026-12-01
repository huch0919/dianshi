package com.dianshi.common.money;

import java.util.Objects;

/**
 * 金额值对象：以「分」为单位的非负整数。禁止浮点与 BigDecimal 参与业务计算。
 */
public record Money(long cents) implements Comparable<Money> {

    public Money {
        if (cents < 0) {
            throw new IllegalArgumentException("金额不能为负: " + cents + " 分");
        }
    }

    public static Money zero() {
        return new Money(0L);
    }

    public static Money ofCents(long cents) {
        return new Money(cents);
    }

    public Money plus(Money other) {
        Objects.requireNonNull(other, "other");
        return new Money(Math.addExact(cents, other.cents));
    }

    public Money minus(Money other) {
        Objects.requireNonNull(other, "other");
        long result = Math.subtractExact(cents, other.cents);
        if (result < 0) {
            throw new IllegalArgumentException("扣减后金额为负: " + cents + " - " + other.cents);
        }
        return new Money(result);
    }

    /**
     * 按基点比例取整（四舍五入到分）。
     */
    public Money multiply(Bps bps) {
        Objects.requireNonNull(bps, "bps");
        long numerator = Math.multiplyExact(cents, bps.value());
        return new Money(roundHalfUp(numerator, 10_000L));
    }

    public boolean isZero() {
        return cents == 0L;
    }

    @Override
    public int compareTo(Money other) {
        return Long.compare(cents, other.cents);
    }

    private static long roundHalfUp(long numerator, long denominator) {
        return Math.floorDiv(Math.addExact(numerator, denominator / 2), denominator);
    }
}
