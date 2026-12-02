package com.dianshi.settlement.refund;

import java.time.Instant;

/**
 * refund_record 行（退款单，data-model §12）。
 * 试课退款无订单：order_no/trial_no 至少一个非空（V1 CHECK 兜底）。
 */
public record RefundRecord(
        Long id,
        String refundNo,
        String orderNo,
        String trialNo,
        String lessonNo,
        long amount,
        String reasonCode,
        String status,
        String externalRefundNo,
        String idemKey,
        int retryCount,
        Instant nextRetryAt,
        String failCode,
        boolean manualRequired,
        String opsCaseNo,
        Instant createdAt) {
}
