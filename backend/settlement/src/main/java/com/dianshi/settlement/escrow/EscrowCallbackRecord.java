package com.dianshi.settlement.escrow;

import java.time.Instant;

/**
 * escrow_callback 行（托管回调原文，data-model §12，append-only）。
 */
public record EscrowCallbackRecord(
        Long id,
        String escrowTxnNo,
        String orderNo,
        String eventType,
        String status,
        long amountCents,
        String currency,
        Instant occurredAt,
        String payload,
        String payloadDigest,
        boolean signatureOk,
        String processStatus,
        Instant receivedAt) {
}
