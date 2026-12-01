package com.dianshi.common.error;

/**
 * 状态机白名单之外的迁移。
 */
public class IllegalStateTransitionException extends BusinessException {

    public <E extends Enum<E>> IllegalStateTransitionException(E from, E to) {
        super(ErrorCode.ILLEGAL_STATE_TRANSITION, "不允许的状态迁移: " + from + " -> " + to);
    }

    public IllegalStateTransitionException(String message) {
        super(ErrorCode.ILLEGAL_STATE_TRANSITION, message);
    }
}
