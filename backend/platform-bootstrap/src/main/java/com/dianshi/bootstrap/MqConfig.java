package com.dianshi.bootstrap;

import com.dianshi.common.mq.MessageSender;
import com.dianshi.common.mq.RocketMqMessageSender;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RocketMQ 生产端装配。dianshi.mq.enabled=false 时发送器直接抛错，
 * 消息仍由本地消息表保底，待 MQ 恢复后由补发任务重投（T009）。
 */
@Configuration
public class MqConfig {

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(name = "dianshi.mq.enabled", havingValue = "true")
    public DefaultMQProducer defaultMQProducer(
            @Value("${dianshi.mq.nameserver:localhost:9876}") String nameserver,
            @Value("${dianshi.mq.producer-group:dianshi-producer}") String producerGroup) throws Exception {
        DefaultMQProducer producer = new DefaultMQProducer(producerGroup);
        producer.setNamesrvAddr(nameserver);
        producer.start();
        return producer;
    }

    @Bean
    @ConditionalOnProperty(name = "dianshi.mq.enabled", havingValue = "true")
    public MessageSender rocketMqMessageSender(DefaultMQProducer producer) {
        return new RocketMqMessageSender(producer);
    }

    @Bean
    @ConditionalOnProperty(name = "dianshi.mq.enabled", havingValue = "false", matchIfMissing = true)
    public MessageSender unavailableMessageSender() {
        return (topic, aggregateNo, payload) -> {
            throw new IllegalStateException("RocketMQ is disabled, message stays in outbox: " + topic);
        };
    }
}
