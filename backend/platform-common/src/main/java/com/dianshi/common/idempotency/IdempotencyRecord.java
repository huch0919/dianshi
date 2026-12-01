package com.dianshi.common.idempotency;

import java.time.Instant;

/**
 * 幂等记录（对应 data-model.idempotency_record）。result_ref 为空表示首次请求尚未完成。
 */
public record IdempotencyRecord(String idemKey,
                                String scope,
                                String requestHash,
                                String resultRef,
                                Instant createdAt) {

    public boolean finished() {
        return resultRef != null && !resultRef.isBlank();
    }
}
