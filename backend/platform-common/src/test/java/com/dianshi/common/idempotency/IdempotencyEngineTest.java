package com.dianshi.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import com.dianshi.common.error.IdempotencyConflictException;
import com.dianshi.common.error.IdempotencyInProgressException;
import com.dianshi.common.error.IdempotencyResultUnavailableException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IdempotencyEngineTest {

    private InMemoryIdempotencyRepository repository;
    private InMemoryIdempotencyStore store;
    private IdempotencyEngine engine;
    private final AtomicInteger executions = new AtomicInteger();

    @BeforeEach
    void setUp() {
        repository = new InMemoryIdempotencyRepository();
        store = new InMemoryIdempotencyStore();
        engine = new IdempotencyEngine(repository, store, new ObjectMapper(), 60, 24);
    }

    @Test
    void replayReturnsFirstResultAndExecutesOnce() throws Throwable {
        String first = engine.execute("ORDER:A1", "ORDER", "hash-1", String.class, () -> {
            executions.incrementAndGet();
            return "first-result";
        });
        String second = engine.execute("ORDER:A1", "ORDER", "hash-1", String.class, () -> {
            executions.incrementAndGet();
            return "should-not-run";
        });

        assertThat(first).isEqualTo("first-result");
        assertThat(second).isEqualTo("first-result");
        assertThat(executions).hasValue(1);
        assertThat(repository.records).hasSize(1);
        assertThat(repository.records.get("ORDER:A1").resultRef()).isNotBlank();
    }

    @Test
    void sameKeyWithDifferentPayloadIsConflict() throws Throwable {
        engine.execute("ORDER:A2", "ORDER", "hash-1", String.class, () -> {
            executions.incrementAndGet();
            return "ok";
        });

        assertThatThrownBy(() -> engine.execute("ORDER:A2", "ORDER", "hash-2", String.class, () -> {
            executions.incrementAndGet();
            return "hacked";
        })).isInstanceOf(IdempotencyConflictException.class);
        assertThat(executions).hasValue(1);
    }

    @Test
    void concurrentSameKeyIsInProgress() throws Throwable {
        store.acquire("ORDER:A3", "hash-1", Duration.ofSeconds(60));

        assertThatThrownBy(() -> engine.execute("ORDER:A3", "ORDER", "hash-1", String.class, () -> "ok"))
                .isInstanceOf(IdempotencyInProgressException.class);
        assertThat(executions).hasValue(0);
    }

    @Test
    void finishedRecordWithoutCachedResultIsControlledFailure() throws Throwable {
        repository.insert(new IdempotencyRecord("ORDER:A4", "ORDER", "hash-1", "missing-ref", Instant.now()));

        assertThatThrownBy(() -> engine.execute("ORDER:A4", "ORDER", "hash-1", String.class, () -> "ok"))
                .isInstanceOf(IdempotencyResultUnavailableException.class);
        assertThat(executions).hasValue(0);
    }

    @Test
    void failedActionReleasesLockAndAllowsRetry() throws Throwable {
        assertThatThrownBy(() -> engine.execute("ORDER:A5", "ORDER", "hash-1", String.class, () -> {
            throw new IllegalStateException("下游失败");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(repository.records).isEmpty();
        assertThat(store.lockHash("ORDER:A5")).isNull();

        String retried = engine.execute("ORDER:A5", "ORDER", "hash-1", String.class, () -> "retry-ok");
        assertThat(retried).isEqualTo("retry-ok");
    }
}
