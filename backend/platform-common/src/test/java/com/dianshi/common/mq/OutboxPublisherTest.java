package com.dianshi.common.mq;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OutboxPublisherTest {

    static class FakeOutboxRepository implements OutboxRepository {

        final Map<Long, OutboxMessage> rows = new LinkedHashMap<>();
        private long sequence;

        @Override
        public long insert(String eventType, String aggregateNo, String payload) {
            long id = ++sequence;
            rows.put(id, new OutboxMessage(id, eventType, aggregateNo, payload, "PENDING", 0, null));
            return id;
        }

        @Override
        public List<OutboxMessage> findDue(Instant now, int limit) {
            return rows.values().stream().filter(row -> "PENDING".equals(row.status())).limit(limit).toList();
        }

        @Override
        public int markSent(long id) {
            return replace(id, "SENT", rows.get(id).retryCount(), null);
        }

        @Override
        public int markFailed(long id, int retryCount, Instant nextRetryAt) {
            return replace(id, "PENDING", retryCount, nextRetryAt);
        }

        @Override
        public int markDead(long id, int retryCount) {
            return replace(id, "FAILED", retryCount, null);
        }

        private int replace(long id, String status, int retryCount, Instant nextRetryAt) {
            OutboxMessage row = rows.get(id);
            if (row == null) {
                return 0;
            }
            rows.put(id, new OutboxMessage(row.id(), row.eventType(), row.aggregateNo(), row.payload(),
                    status, retryCount, nextRetryAt));
            return 1;
        }
    }

    static class FakeSender implements MessageSender {

        final List<String> topics = new ArrayList<>();
        boolean failing;

        @Override
        public void send(String topic, String aggregateNo, String payload) throws Exception {
            if (failing) {
                throw new IllegalStateException("broker down");
            }
            topics.add(topic);
        }
    }

    private FakeOutboxRepository repository;
    private FakeSender sender;

    @BeforeEach
    void setUp() {
        repository = new FakeOutboxRepository();
        sender = new FakeSender();
    }

    @Test
    void publishThenRelayMarksSentWithRoutedTopic() {
        OutboxPublisher publisher = new OutboxPublisher(repository, sender, new ObjectMapper(), 3);

        long id = publisher.publish("LESSON_CONFIRMED", "L-1", Map.of("lessonNo", "L-1"));
        int sent = publisher.relay(10);

        assertThat(sent).isEqualTo(1);
        assertThat(repository.rows.get(id).status()).isEqualTo("SENT");
        assertThat(sender.topics).containsExactly(OutboxTopics.LESSON_CONFIRMED);
    }

    @Test
    void failureIsRetriedThenGoesDeadAfterMaxAttempts() {
        sender.failing = true;
        OutboxPublisher publisher = new OutboxPublisher(repository, sender, new ObjectMapper(), 3);

        long id = publisher.publish("SETTLE_READY", "S-1", Map.of("settleNo", "S-1"));

        publisher.relay(10);
        assertThat(repository.rows.get(id).status()).isEqualTo("PENDING");
        assertThat(repository.rows.get(id).retryCount()).isEqualTo(1);
        assertThat(repository.rows.get(id).nextRetryAt()).isNotNull();

        publisher.relay(10);
        assertThat(repository.rows.get(id).retryCount()).isEqualTo(2);

        publisher.relay(10);
        assertThat(repository.rows.get(id).status()).isEqualTo("FAILED");
        assertThat(repository.rows.get(id).retryCount()).isEqualTo(3);
    }

    @Test
    void routesSettlementAndNotifyTopics() {
        assertThat(OutboxTopics.topicOf("SETTLE_CONFIRMED")).isEqualTo(OutboxTopics.SETTLEMENT);
        assertThat(OutboxTopics.topicOf("REFUND_SETTLED")).isEqualTo(OutboxTopics.SETTLEMENT);
        assertThat(OutboxTopics.topicOf("REVIEW_PUBLISHED")).isEqualTo(OutboxTopics.NOTIFY);
        assertThat(OutboxTopics.topicOf("LESSON_STARTED")).isEqualTo(OutboxTopics.LESSON_CONFIRMED);
    }
}
