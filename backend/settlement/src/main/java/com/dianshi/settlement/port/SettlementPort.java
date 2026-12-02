package com.dianshi.settlement.port;

/**
 * settlement 对 booking 暴露的最小端口（plan：booking ──► settlement(port)）。
 * <p>
 * booking 只经本端口与资金上下文交互，禁止直连资金表；settlement 的实现保证幂等：
 * 同一 {@code orderNo} 重复建账返回既有账户 id，同一 {@code trialNo} 重复申请退款返回既有退款单。
 * </p>
 */
public interface SettlementPort {

    /**
     * 订单创建时开立托管账户（T048 建账）。settlement 不读 ds_domain，
     * 因此期望总额由 booking 在建账时写入，供托管回调金额一致性校验（T099）。
     *
     * @return 托管账户 id
     */
    long openEscrowAccount(String orderNo, long expectedTotalCents);

    /**
     * 试课退款申请（T049，首课不满意全额退款，无需举证）。
     * settlement 以 {@code trialNo:refund} 为幂等键创建 refund_record（状态 PROCESSING），
     * 实际退款结果由托管方 refund-callback 异步驱动（T100 完成终态推进）。
     */
    RefundTicket requestTrialRefund(String trialNo, long amountCents, String reasonCode);

    /**
     * 退款受理回执。status 为 settlement 侧 refund_record 的当前状态
     * （PROCESSING = 已受理待托管方回调）。
     */
    record RefundTicket(String refundNo, long amount, String status) {
    }
}
