package com.dianshi.common.mq;

import java.time.Instant;

/**
 * outbox_message 行快照。status 取值 PENDING/SENT/FAILED（data-model）。
 */
public record OutboxMessage(Long id,
                            String eventType,
                            String aggregateNo,
                            String payload,
                            String status,
                            int retryCount,
                            Instant nextRetryAt) {
}
