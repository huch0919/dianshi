package com.dianshi.common.idempotency;

import java.time.Duration;
import java.util.Optional;

/**
 * 幂等缓存端口：Redis SETNX 锁用于前置去重，结果存储用于重放首次响应。
 */
public interface IdempotencyStore {

    /**
     * SETNX 语义：键不存在时写入并返回 true。
     */
    boolean acquire(String lockKey, String requestHash, Duration ttl);

    /**
     * 读取当前锁值（请求摘要）；不存在返回 null。
     */
    String lockHash(String lockKey);

    void putResult(String resultRef, String payload, Duration ttl);

    Optional<String> getResult(String resultRef);

    void release(String lockKey);
}
