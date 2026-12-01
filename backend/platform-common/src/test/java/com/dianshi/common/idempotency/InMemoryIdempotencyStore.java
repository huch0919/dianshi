package com.dianshi.common.idempotency;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

class InMemoryIdempotencyStore implements IdempotencyStore {

    final Map<String, String> locks = new LinkedHashMap<>();
    final Map<String, String> results = new LinkedHashMap<>();

    @Override
    public synchronized boolean acquire(String lockKey, String requestHash, Duration ttl) {
        if (locks.containsKey(lockKey)) {
            return false;
        }
        locks.put(lockKey, requestHash);
        return true;
    }

    @Override
    public synchronized String lockHash(String lockKey) {
        return locks.get(lockKey);
    }

    @Override
    public synchronized void putResult(String resultRef, String payload, Duration ttl) {
        results.put(resultRef, payload);
    }

    @Override
    public synchronized Optional<String> getResult(String resultRef) {
        return Optional.ofNullable(results.get(resultRef));
    }

    @Override
    public synchronized void release(String lockKey) {
        locks.remove(lockKey);
    }
}
