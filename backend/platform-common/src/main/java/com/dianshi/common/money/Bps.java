package com.dianshi.common.money;

/**
 * 费率值对象：整数基点（1 bps = 0.01%）。平台服务费只允许 [800, 1200] bps。
 */
public record Bps(int value) {

    public static final int MIN_FEE_BPS = 800;
    public static final int MAX_FEE_BPS = 1200;

    public Bps {
        if (value < MIN_FEE_BPS || value > MAX_FEE_BPS) {
            throw new IllegalArgumentException(
                    "费率基点必须在 " + MIN_FEE_BPS + "~" + MAX_FEE_BPS + " 之间，实际 " + value);
        }
    }

    public static Bps ofFeeRate(int value) {
        return new Bps(value);
    }

    public static Bps minFeeRate() {
        return new Bps(MIN_FEE_BPS);
    }

    public static Bps maxFeeRate() {
        return new Bps(MAX_FEE_BPS);
    }
}
