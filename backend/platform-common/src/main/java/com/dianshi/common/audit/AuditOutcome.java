package com.dianshi.common.audit;

/**
 * 审计结果包装：业务方法通过它显式提供目标对象、前后值与原因。
 */
public record AuditOutcome<T>(String targetNo,
                              Object before,
                              Object after,
                              String reason,
                              T data) {

    public static <T> AuditOutcome<T> of(String targetNo, Object before, Object after, String reason, T data) {
        return new AuditOutcome<>(targetNo, before, after, reason, data);
    }
}
