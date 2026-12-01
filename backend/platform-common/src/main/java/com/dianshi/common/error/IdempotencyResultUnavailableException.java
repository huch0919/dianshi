package com.dianshi.common.error;

/**
 * 幂等重放时首次结果已过期或丢失。
 */
public class IdempotencyResultUnavailableException extends BusinessException {

    public IdempotencyResultUnavailableException(String idemKey) {
        super(ErrorCode.IDEM_RESULT_UNAVAILABLE, "幂等键 " + idemKey + " 的首次结果不可用，请勿重试写操作");
    }
}
