package com.dianshi.identity.pii;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * 监护人单独授权服务：生成 consentRef（GC + UTC 时间戳 + 6 位随机段）落库并返回记录；
 * statusOf 判定当前授权状态（revokedAt 非空 → REVOKED，否则 GRANTED；
 * EXPIRED 状态由后续任务按授权策略扩展）。
 */
@Service
public class GuardianConsentService {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final GuardianConsentRepository repository;
    private final ObjectMapper objectMapper;

    public GuardianConsentService(GuardianConsentRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    /**
     * 创建授权记录：scope 记录 policyVersion 与 confirmed 标记，供导出与追溯；
     * channel 为授予渠道（APP/WEB/OFFLINE），由调用方保证取值。
     */
    public GuardianConsentRecord createConsent(String personRef, String policyVersion,
                                               String channel, boolean confirmed) {
        GuardianConsentRecord record = new GuardianConsentRecord(
                "GC" + STAMP.format(Instant.now()) + randomDigits(),
                personRef,
                scopeJson(policyVersion, confirmed),
                Instant.now(),
                null,
                channel);
        repository.insert(record);
        return record;
    }

    /** 授权状态：REVOKED（已撤销）/ GRANTED（有效）。 */
    public String statusOf(GuardianConsentRecord record) {
        return record.revokedAt() != null ? "REVOKED" : "GRANTED";
    }

    private String scopeJson(String policyVersion, boolean confirmed) {
        try {
            return objectMapper.writeValueAsString(Map.of(
                    "policyVersion", policyVersion == null ? "" : policyVersion,
                    "confirmed", confirmed));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("scope JSON 序列化失败", e);
        }
    }

    private static String randomDigits() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }
}
