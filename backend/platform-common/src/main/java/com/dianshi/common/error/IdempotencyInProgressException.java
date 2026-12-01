package com.dianshi.common.error;

/**
 * 相同幂等键的首次请求尚未完成。
 */
public class IdempotencyInProgressException extends BusinessException {

    public IdempotencyInProgressException(String idemKey) {
        super(ErrorCode.IDEM_IN_PROGRESS, "幂等键 " + idemKey + " 的首次请求仍在处理中");
    }
}
