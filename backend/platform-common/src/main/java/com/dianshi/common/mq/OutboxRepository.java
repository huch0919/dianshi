package com.dianshi.common.mq;

import java.time.Instant;
import java.util.List;

/**
 * 本地消息表持久化端口。
 */
public interface OutboxRepository {

    long insert(String eventType, String aggregateNo, String payload);

    List<OutboxMessage> findDue(Instant now, int limit);

    int markSent(long id);

    int markFailed(long id, int retryCount, Instant nextRetryAt);

    /**
     * 达到最大重试次数后置为 FAILED（死信），等待人工处理，不再自动重发。
     */
    int markDead(long id, int retryCount);
}
