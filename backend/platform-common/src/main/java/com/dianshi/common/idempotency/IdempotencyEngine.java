package com.dianshi.common.idempotency;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import com.dianshi.common.error.IdempotencyConflictException;
import com.dianshi.common.error.IdempotencyInProgressException;
import com.dianshi.common.error.IdempotencyResultUnavailableException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 幂等执行引擎：Redis SETNX 前置去重 + 数据库唯一约束兜底 + 首次结果重放。
 * <p>
 * 数据库表只有 result_ref（见 data-model），用它区分「处理中（空）」与「已成功（非空）」，
 * 不额外引入状态列；失败时删除未完成记录，允许同键同参重试。
 */
@Component
public class IdempotencyEngine {

    /**
     * 允许抛出受检异常的调用动作，方便 AOP 直接代理业务方法。
     */
    @FunctionalInterface
    public interface Action<T> {
        T run() throws Throwable;
    }

    private final IdempotencyRepository repository;
    private final IdempotencyStore store;
    private final ObjectMapper objectMapper;
    private final Duration lockTtl;
    private final Duration resultTtl;

    public IdempotencyEngine(IdempotencyRepository repository,
                             IdempotencyStore store,
                             ObjectMapper objectMapper,
                             @Value("${dianshi.idempotency.lock-ttl-seconds:60}") long lockTtlSeconds,
                             @Value("${dianshi.idempotency.result-ttl-hours:24}") long resultTtlHours) {
        this.repository = repository;
        this.store = store;
        this.objectMapper = objectMapper;
        this.lockTtl = Duration.ofSeconds(lockTtlSeconds);
        this.resultTtl = Duration.ofHours(resultTtlHours);
    }

    public <T> T execute(String idemKey,
                         String scope,
                         String requestHash,
                         Class<T> resultType,
                         Action<T> action) throws Throwable {
        boolean acquired = store.acquire(idemKey, requestHash, lockTtl);
        if (!acquired) {
            String heldHash = store.lockHash(idemKey);
            if (heldHash != null && !heldHash.equals(requestHash)) {
                throw new IdempotencyConflictException(idemKey);
            }
            IdempotencyRecord existing = repository.find(idemKey).orElse(null);
            if (existing != null && existing.finished()) {
                return replay(existing, requestHash, resultType);
            }
            throw new IdempotencyInProgressException(idemKey);
        }

        try {
            IdempotencyRecord existing = repository.find(idemKey).orElse(null);
            if (existing != null) {
                if (!existing.requestHash().equals(requestHash)) {
                    throw new IdempotencyConflictException(idemKey);
                }
                if (existing.finished()) {
                    return replay(existing, requestHash, resultType);
                }
            } else if (!repository.insert(new IdempotencyRecord(
                    idemKey, scope, requestHash, null, java.time.Instant.now()))) {
                IdempotencyRecord winner = repository.find(idemKey)
                        .orElseThrow(() -> new IdempotencyInProgressException(idemKey));
                if (!winner.requestHash().equals(requestHash)) {
                    throw new IdempotencyConflictException(idemKey);
                }
                if (winner.finished()) {
                    return replay(winner, requestHash, resultType);
                }
            }

            T result;
            try {
                result = action.run();
            } catch (Throwable failure) {
                repository.deleteUnfinished(idemKey);
                throw failure;
            }

            String resultRef = UUID.randomUUID().toString().replace("-", "");
            String payload = objectMapper.writeValueAsString(result);
            store.putResult(resultRef, payload, resultTtl);
            if (repository.markSucceeded(idemKey, resultRef) == 0) {
                IdempotencyRecord winner = repository.find(idemKey)
                        .orElseThrow(() -> new IdempotencyResultUnavailableException(idemKey));
                return replay(winner, requestHash, resultType);
            }
            return result;
        } catch (Throwable failure) {
            store.release(idemKey);
            throw failure;
        }
    }

    private <T> T replay(IdempotencyRecord record, String requestHash, Class<T> resultType) throws Throwable {
        if (!record.requestHash().equals(requestHash)) {
            throw new IdempotencyConflictException(record.idemKey());
        }
        Optional<String> payload = store.getResult(record.resultRef());
        if (payload.isEmpty()) {
            // 结果缓存已过期：按 DB 已完成的幂等状态返回受控错误，绝不重复执行写操作。
            throw new IdempotencyResultUnavailableException(record.idemKey());
        }
        return objectMapper.readValue(payload.get(), resultType);
    }
}
