package com.dianshi.settlement.escrow;

/**
 * 托管流水查证响应（契约 EscrowTransaction）。
 * occurredAt 为 ISO-8601 date-time 字符串（UTC）。
 */
public record EscrowTransaction(
        String escrowTxnNo,
        String orderNo,
        String eventType,
        String status,
        long amountCents,
        String occurredAt,
        String failureCode) {
}
