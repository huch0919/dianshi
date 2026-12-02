package com.dianshi.booking.domain;

/**
 * 爽约责任方与对应退款比例认定（data-model §7 no_show_party 枚举，试课与正课均适用）。
 * <ul>
 *   <li>TEACHER / PLATFORM → 10000（全退）；</li>
 *   <li>GUARDIAN → 5000（半退，剩余 50% 为教师补偿，M4 结算侧处理）；</li>
 *   <li>NONE → 0（正常完成，不触发退款）。</li>
 * </ul>
 * trial_lesson 的 no_show 三列（no_show_party/no_show_at/refund_ratio_bps）为 M3 对 §5 的补充，
 * 取值域与本枚举及 CHECK (refund_ratio_bps IN (0,5000,10000)) 对齐。
 */
public enum NoShowParty {

    NONE(0),
    GUARDIAN(5000),
    TEACHER(10000),
    PLATFORM(10000);

    private final int refundRatioBps;

    NoShowParty(int refundRatioBps) {
        this.refundRatioBps = refundRatioBps;
    }

    /** 认定的退款比例（基点）：10000 全退 / 5000 半退 / 0 不退。 */
    public int refundRatioBps() {
        return refundRatioBps;
    }
}
