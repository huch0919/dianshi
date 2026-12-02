package com.dianshi.booking.event;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * booking 模块的 MQ 事件处理器接口：按 payload JSON 的 eventType 字段路由。
 * 实现方声明自己支持的事件类型；bootstrap 的消费端按注入顺序取第一个匹配者分发。
 */
public interface MqEventHandler {

    /** 本处理器支持的事件类型（如 SETTLE_ESCROW_DEPOSITED）。 */
    String supportedEventType();

    /**
     * 处理事件载荷。处理失败应抛出异常（由消费端记日志并 RECONSUME_LATER，MQ 重投兜底），
     * 不得吞错。
     */
    void handle(JsonNode payload);
}
