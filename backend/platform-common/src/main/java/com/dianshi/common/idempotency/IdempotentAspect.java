package com.dianshi.common.idempotency;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * 幂等切面：读取 Idempotency-Key，计算请求摘要，委托 {@link IdempotencyEngine}。
 */
@Aspect
@Component
public class IdempotentAspect {

    private static final String HEADER = "Idempotency-Key";

    private final IdempotencyEngine engine;
    private final ObjectMapper objectMapper;

    public IdempotentAspect(IdempotencyEngine engine, ObjectMapper objectMapper) {
        this.engine = engine;
        this.objectMapper = objectMapper;
    }

    @Around("@annotation(idempotent)")
    public Object around(ProceedingJoinPoint joinPoint, Idempotent idempotent) throws Throwable {
        String rawKey = currentHeader();
        if (rawKey == null || rawKey.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少 " + HEADER + " 请求头");
        }
        String idemKey = idempotent.scope().name() + ":" + rawKey.trim();
        String requestHash = sha256(objectMapper.writeValueAsBytes(joinPoint.getArgs()));
        Method method = ((MethodSignature) joinPoint.getSignature()).getMethod();
        return engine.execute(idemKey, idempotent.scope().name(), requestHash,
                (Class<Object>) method.getReturnType(), joinPoint::proceed);
    }

    private String currentHeader() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            return request.getHeader(HEADER);
        }
        return null;
    }

    private String sha256(byte[] payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(payload));
        } catch (NoSuchAlgorithmException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "SHA-256 不可用", ex);
        }
    }
}
