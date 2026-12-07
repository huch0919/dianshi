package com.dianshi.identity.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.common.export.ExportSlice;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.identity.pii.GuardianConsentRecord;
import com.dianshi.identity.pii.GuardianConsentRepository;
import com.dianshi.identity.pii.PiiPersonRecord;
import com.dianshi.identity.pii.PiiPersonRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T101 验收：仅返回该 subjectNo 的授权记录；解密失败只返回元数据（无明文）；
 * X-Internal-Token 无效返回 401。
 */
class ConsentExportControllerTest {

    private static final String TOKEN = "test-internal-token";

    @Test
    @DisplayName("令牌无效/缺失：401")
    void invalidTokenRejected() {
        Fixture f = new Fixture();

        assertThatThrownBy(() -> f.controller.exportConsents("S001", "STUDENT", "wrong"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
        assertThatThrownBy(() -> f.controller.exportConsents("S001", "STUDENT", null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);
    }

    @Test
    @DisplayName("仅返回该 subjectNo 的授权记录（学生 personRef=PS-学号）")
    void onlyRequestedSubjectConsents() {
        Fixture f = new Fixture();
        when(f.consentRepository.findByPersonRef("PS-S001")).thenReturn(List.of(
                new GuardianConsentRecord("GC1", "PS-S001", "{\"policyVersion\":\"v1\",\"confirmed\":true}",
                        Instant.parse("2026-12-01T00:00:00Z"), null, "APP")));

        ExportSlice slice = f.controller.exportConsents("S001", "STUDENT", TOKEN);

        verify(f.consentRepository).findByPersonRef("PS-S001");
        assertThat(slice.domain()).isEqualTo("identity");
        assertThat(slice.subjectNo()).isEqualTo("S001");
        assertThat(slice.rowCount()).isEqualTo(1);
        Map<String, Object> row = slice.rows().get(0);
        assertThat(row).containsEntry("recordType", "CONSENT")
                .containsEntry("consentRef", "GC1")
                .containsEntry("personRef", "PS-S001")
                .containsEntry("status", "GRANTED");
        assertThat(castMap(row.get("scope"))).containsEntry("policyVersion", "v1");
    }

    @Test
    @DisplayName("PII 解密失败：只返回元数据，不含任何明文")
    void decryptFailureReturnsMetadataOnly() {
        Fixture f = new Fixture();
        byte[] cipher = "cipher".getBytes(StandardCharsets.UTF_8);
        when(f.consentRepository.findByPersonRef("PS-S002")).thenReturn(List.of());
        when(f.piiPersonRepository.findByPersonRef("PS-S002")).thenReturn(Optional.of(
                new PiiPersonRecord("PS-S002", cipher, cipher, cipher, cipher, 3, false,
                        Instant.parse("2026-12-01T00:00:00Z"))));
        when(f.piiPersonRepository.loadDecrypted(anyString()))
                .thenThrow(new IllegalStateException("tampered"));

        ExportSlice slice = f.controller.exportConsents("S002", "STUDENT", TOKEN);

        Map<String, Object> row = slice.rows().get(0);
        assertThat(row).containsEntry("recordType", "PII_METADATA")
                .containsEntry("decryptStatus", "FAILED")
                .containsEntry("keyVersion", 3)
                .containsEntry("minorFlag", false);
        assertThat(castMap(row.get("fields")))
                .containsEntry("realName", true)
                .containsEntry("phone", true);
        // 元数据键之外不出现任何明文值
        assertThat(row.values()).noneMatch(value -> "cipher".equals(value));
        assertThat(row).doesNotContainKeys("realName", "idCard", "phone", "address");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object value) {
        return (Map<String, Object>) value;
    }

    /** 测试夹具。 */
    private static final class Fixture {
        final GuardianConsentRepository consentRepository = mock(GuardianConsentRepository.class);
        final PiiPersonRepository piiPersonRepository = mock(PiiPersonRepository.class);
        final ConsentExportController controller = new ConsentExportController(
                consentRepository, piiPersonRepository, new ObjectMapper(), TOKEN);
    }
}
