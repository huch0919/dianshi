package com.dianshi.common.mq;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 本地消息表发布器：业务事务内只写 outbox_message，由中继任务补发 MQ，
 * 发送失败按退避重试，超过上限置 FAILED（死信）。
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxRepository repository;
    private final MessageSender sender;
    private final ObjectMapper objectMapper;
    private final int maxAttempts;

    public OutboxPublisher(OutboxRepository repository,
                           MessageSender sender,
                           ObjectMapper objectMapper,
                           @Value("${dianshi.outbox.max-attempts:10}") int maxAttempts) {
        this.repository = repository;
        this.sender = sender;
        this.objectMapper = objectMapper;
        this.maxAttempts = maxAttempts;
    }

    public long publish(String eventType, String aggregateNo, Object payload) {
        try {
            return repository.insert(eventType, aggregateNo, objectMapper.writeValueAsString(payload));
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("事件载荷无法序列化: " + eventType, ex);
        }
    }

    /**
     * @return 本次成功发送的消息数
     */
    public int relay(int limit) {
        List<OutboxMessage> due = repository.findDue(Instant.now(), limit);
        int sent = 0;
        for (OutboxMessage message : due) {
            try {
                sender.send(OutboxTopics.topicOf(message.eventType()), message.aggregateNo(), message.payload());
                repository.markSent(message.id());
                sent++;
            } catch (Exception ex) {
                int nextRetry = message.retryCount() + 1;
                if (nextRetry >= maxAttempts) {
                    repository.markDead(message.id(), nextRetry);
                    log.error("outbox 消息进入死信 id={} event={}", message.id(), message.eventType(), ex);
                } else {
                    repository.markFailed(message.id(), nextRetry, nextRetryAt(nextRetry));
                    log.warn("outbox 消息发送失败 id={} retry={}", message.id(), nextRetry, ex);
                }
            }
        }
        return sent;
    }

    private Instant nextRetryAt(int retryCount) {
        long delaySeconds = Math.min(retryCount, 5) * 10L;
        return Instant.now().plus(Duration.ofSeconds(delaySeconds));
    }
}
