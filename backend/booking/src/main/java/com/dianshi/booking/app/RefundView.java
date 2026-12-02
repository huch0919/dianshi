package com.dianshi.booking.app;

/**
 * 试课退款受理回执（契约 parent-api Refund，HTTP 202）。
 * status 为 settlement 侧 refund_record 当前状态（PROCESSING = 已受理待托管方回调）；
 * expectedArrivalDays 承诺到账工作日数（默认 3）。
 */
public record RefundView(
        String refundNo,
        long amount,
        String status,
        int expectedArrivalDays) {
}
