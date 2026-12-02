package com.dianshi.common.error;

import java.util.Collections;
import java.util.Map;

/**
 * 携带结构化扩展字段的业务异常：响应体在 code/message/traceId 之外，
 * 将 details 逐项平铺到响应顶层（契约 allOf Error + insufficientReason/relaxable
 * 这类扩展字段的平铺语义）。既有 {@link BusinessException} 的处理行为保持不变。
 */
public class DetailBusinessException extends BusinessException {

    private final Map<String, Object> details;

    public DetailBusinessException(ErrorCode errorCode, String message, Map<String, Object> details) {
        super(errorCode, message);
        this.details = details == null ? Map.of() : Collections.unmodifiableMap(details);
    }

    public static DetailBusinessException of(ErrorCode errorCode, String message, Map<String, Object> details) {
        return new DetailBusinessException(errorCode, message, details);
    }

    public Map<String, Object> details() {
        return details;
    }
}
