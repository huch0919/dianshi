package com.dianshi.bootstrap;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.dianshi.common.mq.JdbcOutboxRepository;
import com.dianshi.common.mq.MessageSender;
import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.common.mq.OutboxTopics;
import com.dianshi.common.mq.RocketMqMessageSender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T009 真 MQ 验收：MQ 不可用时消息停留在 PENDING 并累计 retry_count，
 * MQ 恢复后由中继补发为 SENT，且消息可被真实消费者收到。
 */
@EnabledIfEnvironmentVariable(named = "CI_MQ_NAMESRV", matches = ".+")
class OutboxRealMqTest {

    private static final String NAMESRV = System.getenv("CI_MQ_NAMESRV");

    @Test
    void pendingMessageIsRelayedAfterMqRecovers() throws Exception {
        JdbcTemplate domain = domainTemplate();
        JdbcOutboxRepository repository = new JdbcOutboxRepository(domain);
        ObjectMapper objectMapper = new ObjectMapper();
        String aggregateNo = "IT-ORDER-" + UUID.randomUUID();

        OutboxPublisher unavailablePublisher = new OutboxPublisher(
                repository, senderFor("127.0.0.1:19876"), objectMapper, 10);
        long id = unavailablePublisher.publish("LESSON_CONFIRMED", aggregateNo,
                Map.of("orderNo", aggregateNo, "lessonNo", "L-1"));

        assertThat(unavailablePublisher.relay(10)).as("MQ 不可用时不应有消息发出").isZero();
        Map<String, Object> pending = domain.queryForMap(
                "SELECT status, retry_count FROM outbox_message WHERE id = ?", id);
        assertThat(pending.get("status")).isEqualTo("PENDING");
        assertThat(((Number) pending.get("retry_count")).intValue()).isEqualTo(1);

        domain.update("UPDATE outbox_message SET next_retry_at = ? WHERE id = ?",
                java.sql.Timestamp.from(Instant.now()), id);

        CountDownLatch received = new CountDownLatch(1);
        AtomicReference<String> body = new AtomicReference<>();

        OutboxPublisher recoveredPublisher = new OutboxPublisher(
                repository, senderFor(NAMESRV), objectMapper, 10);
        assertThat(recoveredPublisher.relay(10)).as("MQ 恢复后应补发 1 条").isEqualTo(1);

        Map<String, Object> sent = domain.queryForMap(
                "SELECT status, retry_count FROM outbox_message WHERE id = ?", id);
        assertThat(sent.get("status")).isEqualTo("SENT");
        assertThat(((Number) sent.get("retry_count")).intValue()).isEqualTo(1);

        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer("IT-GROUP-" + UUID.randomUUID());
        consumer.setNamesrvAddr(NAMESRV);
        consumer.setConsumeFromWhere(org.apache.rocketmq.common.consumer.ConsumeFromWhere.CONSUME_FROM_FIRST_OFFSET);
        consumer.subscribe(OutboxTopics.LESSON_CONFIRMED, "*");
        consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            String current = new String(messages.get(0).getBody(), java.nio.charset.StandardCharsets.UTF_8);
            // 主题中可能残留历史消息，只认本次 aggregateNo
            if (current.contains(aggregateNo)) {
                body.set(current);
                received.countDown();
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        consumer.start();
        try {
            assertThat(received.await(60, TimeUnit.SECONDS)).as("消费者应收到真实 MQ 消息").isTrue();
            assertThat(body.get()).contains(aggregateNo);
        } finally {
            consumer.shutdown();
            domain.update("DELETE FROM outbox_message WHERE id = ?", id);
        }
    }

    private MessageSender senderFor(String namesrv) throws Exception {
        DefaultMQProducer producer = new DefaultMQProducer("IT-PRODUCER-" + UUID.randomUUID());
        producer.setNamesrvAddr(namesrv);
        producer.setSendMsgTimeout(2000);
        producer.setRetryTimesWhenSendFailed(0);
        producer.start();
        return new RocketMqMessageSender(producer) {
            @Override
            public void send(String topic, String aggregateNo, String payload) throws Exception {
                try {
                    super.send(topic, aggregateNo, payload);
                } finally {
                    producer.shutdown();
                }
            }
        };
    }

    private JdbcTemplate domainTemplate() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl("jdbc:mysql://" + System.getenv("CI_DB_HOST")
                + ":3306/ds_domain?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        dataSource.setUsername("app_domain");
        dataSource.setPassword("app_domain_dev");
        return new JdbcTemplate(dataSource);
    }
}
