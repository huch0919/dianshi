package com.dianshi.ops.notify;

import java.time.Instant;

/**
 * 订阅消息一次性授权票据（002 移动端 T013，data-model §3）。
 *
 * <p>微信订阅消息语义为「一次授权一次下发」，故票据显式建模并在下发时核销：
 * {@code PENDING → SENT / FAILED}，超时未下发置 {@code EXPIRED}。</p>
 */
public record SubscribeGrantRecord(
        Long id,
        String grantNo,
        long receiverAccountId,
        String eventType,
        String templateId,
        String status,
        String bizRef,
        Instant sentAt,
        String failReason,
        Instant createdAt,
        Instant updatedAt) {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_SENT = "SENT";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_EXPIRED = "EXPIRED";
}
