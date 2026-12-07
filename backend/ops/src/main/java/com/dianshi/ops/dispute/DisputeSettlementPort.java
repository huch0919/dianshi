package com.dianshi.ops.dispute;

/**
 * 争议超时裁决的资金处置端口（T085）：退款家长、教师不结算。
 * <p>
 * 由 settlement 域适配实现（ops 不直连资金库），保证两件事在同一裁决下完成。
 */
public interface DisputeSettlementPort {

    /** 将争议订单未消课金额退还家长。 */
    void refundGuardian(String disputeNo, String orderNo);

    /** 标记教师侧不结算（不生成 LESSON_SETTLE 流水）。 */
    void skipTeacherSettlement(String disputeNo, String orderNo);
}
