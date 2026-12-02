package com.dianshi.identity.pii;

import java.time.Instant;

/**
 * pii_guardian_consent 表记录（监护人单独授权）。业务表仅保存 consent_ref 引用；
 * scope 以 JSON 存放授权域清单（含 policyVersion 与 confirmed 标记），channel 为授予渠道。
 */
public record GuardianConsentRecord(
        String consentRef,
        String personRef,
        String scopeJson,
        Instant grantedAt,
        Instant revokedAt,
        String channel) {
}
