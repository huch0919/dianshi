package com.dianshi.ops.action;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.common.idempotency.IdempotencyRecord;
import com.dianshi.common.idempotency.IdempotencyRepository;
import com.dianshi.common.idempotency.IdempotencyStore;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * T086 验收：同一处置请求重复提交，账号状态与降权次数不变。
 */
class ActionIdempotencyTest {

    private ActionIdempotency idempotency;
    private AtomicInteger downweightCount;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        IdempotencyEngine engine = new IdempotencyEngine(
                new MemoryIdempotencyRepository(), new MemoryIdempotencyStore(), mapper, 60, 24);
        idempotency = new ActionIdempotency(engine);
        downweightCount = new AtomicInteger();
    }

    @Test
    @DisplayName("同一请求号重复提交：处置只执行一次，降权次数不变")
    void duplicateRequestAppliedOnce() throws Throwable {
        String first = apply("T001", "DOWNWEIGHT", "REQ-1", "hash-1");
        String second = apply("T001", "DOWNWEIGHT", "REQ-1", "hash-1");

        assertThat(second).isEqualTo(first);
        assertThat(downweightCount.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("不同请求号视为新处置，降权累计")
    void differentRequestAppliedAgain() throws Throwable {
        apply("T001", "DOWNWEIGHT", "REQ-1", "hash-1");
        apply("T001", "DOWNWEIGHT", "REQ-2", "hash-2");

        assertThat(downweightCount.get()).isEqualTo(2);
    }

    @Test
    @DisplayName("幂等键格式为 {targetNo}:{action}:{requestNo}")
    void keyFormat() {
        assertThat(idempotency.key("T001", "FREEZE", "REQ-9")).isEqualTo("T001:FREEZE:REQ-9");
    }

    private String apply(String targetNo, String action, String requestNo, String hash) throws Throwable {
        return idempotency.execute(targetNo, action, requestNo, hash, String.class, () -> {
            downweightCount.incrementAndGet();
            return targetNo + ":" + action + ":APPLIED";
        });
    }

    /** 幂等记录内存实现。 */
    private static final class MemoryIdempotencyRepository implements IdempotencyRepository {
        private final Map<String, IdempotencyRecord> records = new HashMap<>();

        @Override
        public Optional<IdempotencyRecord> find(String idemKey) {
            return Optional.ofNullable(records.get(idemKey));
        }

        @Override
        public boolean insert(IdempotencyRecord record) {
            if (records.containsKey(record.idemKey())) {
                return false;
            }
            records.put(record.idemKey(), record);
            return true;
        }

        @Override
        public int markSucceeded(String idemKey, String resultRef) {
            IdempotencyRecord existing = records.get(idemKey);
            if (existing == null || existing.finished()) {
                return 0;
            }
            records.put(idemKey, new IdempotencyRecord(existing.idemKey(), existing.scope(),
                    existing.requestHash(), resultRef, existing.createdAt()));
            return 1;
        }

        @Override
        public int deleteUnfinished(String idemKey) {
            IdempotencyRecord existing = records.get(idemKey);
            if (existing != null && !existing.finished()) {
                records.remove(idemKey);
                return 1;
            }
            return 0;
        }
    }

    private static final class MemoryIdempotencyStore implements IdempotencyStore {
        private final Map<String, String> locks = new HashMap<>();
        private final Map<String, String> results = new HashMap<>();

        @Override
        public boolean acquire(String lockKey, String requestHash, Duration ttl) {
            return locks.putIfAbsent(lockKey, requestHash) == null;
        }

        @Override
        public String lockHash(String lockKey) {
            return locks.get(lockKey);
        }

        @Override
        public void putResult(String resultRef, String payload, Duration ttl) {
            results.put(resultRef, payload);
        }

        @Override
        public Optional<String> getResult(String resultRef) {
            return Optional.ofNullable(results.get(resultRef));
        }

        @Override
        public void release(String lockKey) {
            locks.remove(lockKey);
        }
    }
}
