package com.dianshi.settlement.escrow;

import java.time.Instant;

/**
 * 托管回调请求体（契约 internal-escrow-api.yaml EscrowCallbackRequest）。
 * 字段校验由 EscrowCallbackService 解析后执行。
 */
public record EscrowCallbackRequest(
        String escrowTxnNo,
        String orderNo,
        String eventType,
        String status,
        long amountCents,
        String currency,
        Instant occurredAt,
        String failureCode,
        String failureMessage) {
}
