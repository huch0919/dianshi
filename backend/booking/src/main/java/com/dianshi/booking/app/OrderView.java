package com.dianshi.booking.app;

/**
 * 订单视图（契约 parent-api Order + 实现超集 feeTier）。
 * unitPrice/totalAmount/platformFeeBps 为下单锁定的成交快照；
 * escrowTxnNo 在托管入账（SETTLE_ESCROW_DEPOSITED）后回填，未入账为 null。
 */
public record OrderView(
        String orderNo,
        String status,
        int packageLessons,
        long unitPrice,
        long totalAmount,
        int platformFeeBps,
        String escrowTxnNo,
        String feeTier) {
}
