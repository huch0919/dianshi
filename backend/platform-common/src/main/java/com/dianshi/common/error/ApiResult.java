package com.dianshi.common.error;

/**
 * 统一响应包装。所有对外响应（含错误）至少包含 code/message/traceId 三个字段。
 */
public record ApiResult<T>(int code, String message, String traceId, T data) {

    public static <T> ApiResult<T> ok(T data) {
        return new ApiResult<>(ErrorCode.OK.code(), ErrorCode.OK.defaultMessage(), TraceIds.current(), data);
    }

    public static <T> ApiResult<T> fail(ErrorCode errorCode) {
        return fail(errorCode, errorCode.defaultMessage());
    }

    public static <T> ApiResult<T> fail(ErrorCode errorCode, String message) {
        String text = message == null || message.isBlank()
                ? errorCode.defaultMessage()
                : errorCode.name() + ": " + message;
        return new ApiResult<>(errorCode.code(), text, TraceIds.current(), null);
    }

    public boolean success() {
        return code == ErrorCode.OK.code();
    }
}
