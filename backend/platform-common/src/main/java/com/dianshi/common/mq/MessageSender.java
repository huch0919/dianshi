package com.dianshi.common.mq;

/**
 * 消息发送端口，便于在无 MQ 环境下替换与测试。
 */
public interface MessageSender {

    void send(String topic, String aggregateNo, String payload) throws Exception;
}
