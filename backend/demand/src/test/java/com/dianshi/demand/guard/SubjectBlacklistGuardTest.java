package com.dianshi.demand.guard;

import java.util.List;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T093 验收：命中黑名单科目返回 422 SUBJECT_NOT_ALLOWED；非学科类科目放行。
 */
class SubjectBlacklistGuardTest {

    @Test
    @DisplayName("K12 学科编码（大小写/空白不敏感）命中黑名单")
    void blacklistedSubjectCodeRejected() {
        assertThatThrownBy(() -> SubjectBlacklistGuard.assertAllowed(List.of(" math "), null))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).errorCode())
                        .isEqualTo(ErrorCode.SUBJECT_NOT_ALLOWED));
        assertThat(ErrorCode.SUBJECT_NOT_ALLOWED.httpStatus()).isEqualTo(422);
        assertThatThrownBy(() -> SubjectBlacklistGuard.assertAllowed(List.of("CHINESE"), null))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("需求文案中的应试关键词命中黑名单")
    void examKeywordInTextRejected() {
        assertThatThrownBy(() -> SubjectBlacklistGuard.assertAllowed(
                List.of("PIANO"), "准备中考提分"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("中考");
        assertThatThrownBy(() -> SubjectBlacklistGuard.assertAllowed(
                List.of("ART"), "周末 数学 辅导"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("非学科类科目与文案放行")
    void nonAcademicSubjectsAllowed() {
        assertThatCode(() -> SubjectBlacklistGuard.assertAllowed(
                List.of("PIANO", "ART", "CODING"), "培养兴趣与创造力"))
                .doesNotThrowAnyException();
        assertThatCode(() -> SubjectBlacklistGuard.assertAllowed(null, null))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("编码判定工具与集合口径一致")
    void isBlacklistedCodeMatchesSet() {
        assertThat(SubjectBlacklistGuard.isBlacklistedCode("Physics")).isTrue();
        assertThat(SubjectBlacklistGuard.isBlacklistedCode("PIANO")).isFalse();
        assertThat(SubjectBlacklistGuard.isBlacklistedCode("")).isFalse();
        assertThat(SubjectBlacklistGuard.isBlacklistedCode(null)).isFalse();
    }
}
