package com.dianshi.demand.privacy;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.identity.pii.GuardianConsentRecord;
import com.dianshi.identity.pii.GuardianConsentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * T092 验收：撤回授权后新请求被拒；未成年人字段按白名单返回并列入 maskedFields；成年人放行。
 */
class MinorDataGuardTest {

    private final GuardianConsentRepository consentRepository = mock(GuardianConsentRepository.class);

    @Test
    @DisplayName("授权有效时未成年人数据可用于新请求")
    void validConsentAllowsUse() {
        when(consentRepository.findByConsentRef("CR-1"))
                .thenReturn(Optional.of(consent("CR-1", null)));

        assertThatCode(() -> MinorDataGuard.assertUsable(minor("CR-1"), consentRepository))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("撤回授权后新请求被拒（MINOR_CONSENT_REQUIRED）")
    void revokedConsentRejectsNewRequests() {
        when(consentRepository.findByConsentRef("CR-2"))
                .thenReturn(Optional.of(consent("CR-2", Instant.parse("2026-12-01T00:00:00Z"))));

        assertThatThrownBy(() -> MinorDataGuard.assertUsable(minor("CR-2"), consentRepository))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).errorCode())
                        .isEqualTo(ErrorCode.MINOR_CONSENT_REQUIRED))
                .hasMessageContaining("撤回");
    }

    @Test
    @DisplayName("缺少 consent_ref 或授权记录不存在同样拒绝")
    void missingConsentRejects() {
        assertThatThrownBy(() -> MinorDataGuard.assertUsable(minor(null), consentRepository))
                .isInstanceOf(BusinessException.class);
        when(consentRepository.findByConsentRef("CR-X")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> MinorDataGuard.assertUsable(minor("CR-X"), consentRepository))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("非未成年人无需授权即可使用")
    void adultNeedsNoConsent() {
        assertThatCode(() -> MinorDataGuard.assertUsable(adult(), consentRepository))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("未成年人字段白名单：仅昵称/学段保留，其余列入 maskedFields")
    void minorFieldsAreWhitelisted() {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("nickname", "小明");
        fields.put("gradeBand", "PRIMARY");
        fields.put("realName", "张三");
        fields.put("school", "实验小学");
        fields.put("preciseAddress", "某路 1 号");
        fields.put("tripTrace", List.of("39.9,116.4"));

        MinorDataGuard.Filtered filtered = MinorDataGuard.filterFields(minor("CR-3"), fields);

        assertThat(filtered.fields()).containsOnlyKeys("nickname", "gradeBand");
        assertThat(filtered.maskedFields())
                .containsExactlyInAnyOrder("realName", "school", "preciseAddress", "tripTrace");
    }

    @Test
    @DisplayName("成年人字段不裁剪且 maskedFields 为空")
    void adultFieldsAreNotMasked() {
        MinorDataGuard.Filtered filtered = MinorDataGuard.filterFields(adult(),
                Map.of("realName", "李四", "nickname", "小李"));

        assertThat(filtered.fields()).containsKeys("realName", "nickname");
        assertThat(filtered.maskedFields()).isEmpty();
    }

    private static StudentProfile minor(String consentRef) {
        return new StudentProfile(1L, "S1", 10L, "PS-1", "小明", "PRIMARY", null,
                true, consentRef, "ACTIVE", Instant.now());
    }

    private static StudentProfile adult() {
        return new StudentProfile(2L, "S2", 10L, "PS-2", "小李", "ADULT", null,
                false, null, "ACTIVE", Instant.now());
    }

    private static GuardianConsentRecord consent(String ref, Instant revokedAt) {
        return new GuardianConsentRecord(ref, "PS-1", "{}", Instant.now(), revokedAt, "APP");
    }
}
