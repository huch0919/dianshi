package com.dianshi.common.error;

/**
 * 同一幂等键提交了不同请求体。
 */
public class IdempotencyConflictException extends BusinessException {

    public IdempotencyConflictException(String idemKey) {
        super(ErrorCode.IDEM_CONFLICT, "幂等键 " + idemKey + " 已绑定其他请求参数");
    }
}
