package com.dianshi.common.mq;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定时补发 outbox 消息。MQ 不可用时消息保持 PENDING，恢复后自动补发。
 */
@Component
@ConditionalOnProperty(name = "dianshi.outbox.scheduler-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelayScheduler {

    private final OutboxPublisher publisher;

    public OutboxRelayScheduler(OutboxPublisher publisher) {
        this.publisher = publisher;
    }

    @Scheduled(fixedDelayString = "${dianshi.outbox.relay-interval-ms:5000}")
    public void relayPending() {
        publisher.relay(100);
    }
}
