package com.dianshi.settlement.settle;

/**
 * T+1 结算幂等键约定（T054 settlement 半，plan D4）。
 * <ul>
 *   <li>教师到手流水：{@code {orderNo}:settle:{lessonNo}}；</li>
 *   <li>平台服务费流水：{@code {orderNo}:fee:{lessonNo}}。</li>
 * </ul>
 * 两类流水各有一条 uk_idem；配合 uk_lesson_entry (lesson_no, entry_type)，
 * 保证并发确认 + MQ 重投下 settlement_ledger 仅一条 LESSON_SETTLE。
 */
public final class SettleIdempotency {

    private SettleIdempotency() {
    }

    /** 教师收入（LESSON_SETTLE）幂等键。 */
    public static String settleKey(String orderNo, String lessonNo) {
        return orderNo + ":settle:" + lessonNo;
    }

    /** 平台服务费（PLATFORM_FEE）幂等键。 */
    public static String platformFeeKey(String orderNo, String lessonNo) {
        return orderNo + ":fee:" + lessonNo;
    }
}
