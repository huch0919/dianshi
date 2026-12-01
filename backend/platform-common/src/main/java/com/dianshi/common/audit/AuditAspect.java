package com.dianshi.common.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

/**
 * 审计切面：方法成功返回后落一条只追加日志；审计写入失败会向上抛出，避免静默丢痕。
 * <p>返回体保持原样：Spring AOP 要求 advice 返回值与目标方法声明返回类型兼容，
 * 因此 {@link AuditOutcome} 由调用方（应用层）解包后取 {@code data()}，切面不做拆包。</p>
 */
@Aspect
@Component
public class AuditAspect {

    private final AuditLogWriter writer;
    private final ObjectMapper objectMapper;

    public AuditAspect(AuditLogWriter writer, ObjectMapper objectMapper) {
        this.writer = writer;
        this.objectMapper = objectMapper;
    }

    @Around("@annotation(audited)")
    public Object around(ProceedingJoinPoint joinPoint, Audited audited) throws Throwable {
        Object result = joinPoint.proceed();
        if (result instanceof AuditOutcome<?> outcome) {
            writer.append(AuditContext.actorAccountId(),
                    AuditContext.actorRole(),
                    audited.action(),
                    outcome.targetNo(),
                    toJson(outcome.before()),
                    toJson(outcome.after()),
                    outcome.reason());
            return result;
        }
        writer.append(AuditContext.actorAccountId(),
                AuditContext.actorRole(),
                audited.action(),
                null,
                null,
                toJson(result),
                null);
        return result;
    }

    private String toJson(Object value) throws JsonProcessingException {
        return objectMapper.writeValueAsString(value);
    }
}
