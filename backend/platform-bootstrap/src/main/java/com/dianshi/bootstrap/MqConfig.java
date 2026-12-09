package com.dianshi.bootstrap;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.dianshi.booking.event.MqEventHandler;
import com.dianshi.bootstrap.notify.NotifyEventConsumer;
import com.dianshi.common.mq.MessageSender;
import com.dianshi.common.mq.RocketMqMessageSender;
import com.dianshi.settlement.settle.SettleConsumer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.client.consumer.listener.ConsumeConcurrentlyStatus;
import org.apache.rocketmq.client.consumer.listener.MessageListenerConcurrently;
import org.apache.rocketmq.client.producer.DefaultMQProducer;
import org.apache.rocketmq.common.message.MessageExt;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RocketMQ 生产端装配 + booking 消费端装配。dianshi.mq.enabled=false 时发送器直接抛错，
 * 消息仍由本地消息表保底，待 MQ 恢复后由补发任务重投（T009）。
 */
@Configuration
public class MqConfig {

    private static final Logger log = LoggerFactory.getLogger(MqConfig.class);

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

    /**
     * booking 消费端（T042/T048 配套）：订阅 settlement 主题，解析 payload JSON 的 eventType
     * 字段路由到 {@link MqEventHandler}（注入有序，取第一个 supported 匹配者）。
     * 处理异常仅记日志并返回 RECONSUME_LATER，由 MQ 重投兜底；无匹配事件类型的事件
     * （settlement 主题上的其他事件）直接确认跳过。
     */
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(name = "dianshi.mq.enabled", havingValue = "true")
    public DefaultMQPushConsumer bookingEventConsumer(
            ObjectMapper objectMapper,
            List<MqEventHandler> handlers,
            @Value("${dianshi.mq.nameserver:localhost:9876}") String nameserver) throws Exception {
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer("dianshi-booking-consumer");
        consumer.setNamesrvAddr(nameserver);
        consumer.subscribe("settlement", "*");
        consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            for (MessageExt message : messages) {
                try {
                    JsonNode payload =
                            objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
                    String eventType = payload.path("eventType").asText(null);
                    handlers.stream()
                            .filter(handler -> handler.supportedEventType().equals(eventType))
                            .findFirst()
                            .ifPresent(handler -> handler.handle(payload));
                } catch (Exception ex) {
                    log.error("booking 消费失败，等待 MQ 重投", ex);
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        consumer.start();
        return consumer;
    }

    /**
     * settlement 消费端（T058）：订阅 lesson-confirmed 主题，处理 LESSON_CONFIRMED——
     * 生成教师收入与平台服务费台账流水并发 SETTLE_COMPLETED。
     * 处理异常返回 RECONSUME_LATER 由 MQ 重投；幂等键保证重投不重复记账。
     */
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(name = "dianshi.mq.enabled", havingValue = "true")
    public DefaultMQPushConsumer settlementLessonConsumer(
            ObjectMapper objectMapper,
            SettleConsumer settleConsumer,
            @Value("${dianshi.mq.nameserver:localhost:9876}") String nameserver) throws Exception {
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer("dianshi-settlement-consumer");
        consumer.setNamesrvAddr(nameserver);
        consumer.subscribe("lesson-confirmed", "*");
        consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            for (MessageExt message : messages) {
                try {
                    JsonNode payload =
                            objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
                    if ("LESSON_CONFIRMED".equals(payload.path("eventType").asText(null))) {
                        settleConsumer.onLessonConfirmed(payload);
                    }
                } catch (Exception ex) {
                    log.error("settlement 消费失败，等待 MQ 重投", ex);
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        consumer.start();
        return consumer;
    }

    /**
     * 订阅消息消费端（T058）：独立 consumer group，订阅 notify、settlement 与 lesson-confirmed
     * 三个主题，交给 {@link NotifyEventConsumer} 翻译为订阅消息下发。
     * <ul>
     *   <li>notify：审核结果 VERIFY_RESULT、确认催办 CONFIRM_LESSON_NUDGE（OutboxTopics 默认路由）；</li>
     *   <li>settlement：退款进展 REFUND_COMPLETED / REFUND_FAILED；</li>
     *   <li>lesson-confirmed：开课提醒 LESSON_REMINDER（LESSON_* 前缀路由到该主题，与结算消费端同主题不同 group）；</li>
     *   <li>未识别事件类型直接确认跳过；处理异常记日志并返回 RECONSUME_LATER 由 MQ 重投兜底，
     *       订阅消息本身失败已在 ops 服务内吞掉（FR-115），不会反复重投。</li>
     * </ul>
     */
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(name = "dianshi.mq.enabled", havingValue = "true")
    public DefaultMQPushConsumer notifyMessageConsumer(
            ObjectMapper objectMapper,
            NotifyEventConsumer notifyEventConsumer,
            @Value("${dianshi.mq.nameserver:localhost:9876}") String nameserver) throws Exception {
        DefaultMQPushConsumer consumer = new DefaultMQPushConsumer("dianshi-notify-consumer");
        consumer.setNamesrvAddr(nameserver);
        consumer.subscribe("notify", "*");
        consumer.subscribe("settlement", "*");
        consumer.subscribe("lesson-confirmed", "*");
        consumer.registerMessageListener((MessageListenerConcurrently) (messages, context) -> {
            for (MessageExt message : messages) {
                try {
                    JsonNode payload =
                            objectMapper.readTree(new String(message.getBody(), StandardCharsets.UTF_8));
                    String eventType = payload.path("eventType").asText(null);
                    if (!notifyEventConsumer.dispatch(eventType, payload)) {
                        log.debug("订阅消息消费端跳过未识别事件 eventType={}", eventType);
                    }
                } catch (Exception ex) {
                    log.error("订阅消息事件消费失败，等待 MQ 重投", ex);
                    return ConsumeConcurrentlyStatus.RECONSUME_LATER;
                }
            }
            return ConsumeConcurrentlyStatus.CONSUME_SUCCESS;
        });
        consumer.start();
        return consumer;
    }
}
