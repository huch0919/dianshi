package com.dianshi.common.mq;

import java.nio.charset.StandardCharsets;

import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.Message;

/**
 * RocketMQ 发送实现。topic 由 {@link OutboxTopics} 固定为三个业务主题。
 */
public class RocketMqMessageSender implements MessageSender {

    private final DefaultMQProducer producer;

    public RocketMqMessageSender(DefaultMQProducer producer) {
        this.producer = producer;
    }

    @Override
    public void send(String topic, String aggregateNo, String payload) throws Exception {
        Message message = new Message(topic, "OUTBOX",
                aggregateNo, payload.getBytes(StandardCharsets.UTF_8));
        producer.send(message);
    }
}
