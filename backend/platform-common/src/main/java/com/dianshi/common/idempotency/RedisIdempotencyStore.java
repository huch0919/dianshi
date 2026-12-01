package com.dianshi.common.idempotency;

import java.time.Duration;
import java.util.Optional;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis 实现：lock:{key} 用于 SETNX 去重；result:{ref} 保存首次响应体。
 */
@Component
public class RedisIdempotencyStore implements IdempotencyStore {

    private static final String LOCK_PREFIX = "idem:lock:";
    private static final String RESULT_PREFIX = "idem:result:";

    private final StringRedisTemplate redisTemplate;

    public RedisIdempotencyStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public boolean acquire(String lockKey, String requestHash, Duration ttl) {
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(LOCK_PREFIX + lockKey, requestHash, ttl);
        return Boolean.TRUE.equals(acquired);
    }

    @Override
    public String lockHash(String lockKey) {
        return redisTemplate.opsForValue().get(LOCK_PREFIX + lockKey);
    }

    @Override
    public void putResult(String resultRef, String payload, Duration ttl) {
        redisTemplate.opsForValue().set(RESULT_PREFIX + resultRef, payload, ttl);
    }

    @Override
    public Optional<String> getResult(String resultRef) {
        return Optional.ofNullable(redisTemplate.opsForValue().get(RESULT_PREFIX + resultRef));
    }

    @Override
    public void release(String lockKey) {
        redisTemplate.delete(LOCK_PREFIX + lockKey);
    }
}
