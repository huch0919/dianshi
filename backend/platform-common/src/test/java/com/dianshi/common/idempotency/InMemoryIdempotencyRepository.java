package com.dianshi.common.idempotency;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

class InMemoryIdempotencyRepository implements IdempotencyRepository {

    final Map<String, IdempotencyRecord> records = new LinkedHashMap<>();

    @Override
    public synchronized Optional<IdempotencyRecord> find(String idemKey) {
        return Optional.ofNullable(records.get(idemKey));
    }

    @Override
    public synchronized boolean insert(IdempotencyRecord record) {
        if (records.containsKey(record.idemKey())) {
            return false;
        }
        records.put(record.idemKey(), record);
        return true;
    }

    @Override
    public synchronized int markSucceeded(String idemKey, String resultRef) {
        IdempotencyRecord existing = records.get(idemKey);
        if (existing == null || existing.finished()) {
            return 0;
        }
        records.put(idemKey, new IdempotencyRecord(existing.idemKey(), existing.scope(),
                existing.requestHash(), resultRef, existing.createdAt()));
        return 1;
    }

    @Override
    public synchronized int deleteUnfinished(String idemKey) {
        IdempotencyRecord existing = records.get(idemKey);
        if (existing == null || existing.finished()) {
            return 0;
        }
        records.remove(idemKey);
        return 1;
    }
}
