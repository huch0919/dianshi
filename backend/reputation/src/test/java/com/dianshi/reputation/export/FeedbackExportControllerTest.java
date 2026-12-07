package com.dianshi.reputation.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.export.ExportSlice;
import com.dianshi.reputation.credit.CreditLedgerRepository;
import com.dianshi.reputation.credit.CreditSnapshot;
import com.dianshi.reputation.domain.Review;
import com.dianshi.reputation.domain.ReviewRepository;
import com.dianshi.reputation.domain.ReviewScores;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T105 验收：返回评价明细与快照序列；家长身份脱敏（仅昵称哈希）；积分无金额字段。
 */
class FeedbackExportControllerTest {

    private static final String TOKEN = "test-internal-token";

    @Test
    @DisplayName("评价明细 + 快照序列，家长身份仅哈希，无金额字段")
    void exportsReviewsAndSnapshotsWithMaskedReviewer() {
        Fixture f = new Fixture();
        when(f.teacherIdPort.findTeacherId("T001")).thenReturn(OptionalLong.of(100L));
        when(f.reviewRepository.findByTeacherId(100L)).thenReturn(List.of(review()));
        when(f.creditLedgerRepository.findSnapshotsByTeacher(100L)).thenReturn(List.of(
                new CreditSnapshot(1L, 100L, Instant.parse("2026-12-01T00:00:00Z"),
                        700, 20, 3, "T2")));

        ExportSlice slice = f.controller.exportFeedback("T001", "TEACHER", TOKEN);

        assertThat(slice.domain()).isEqualTo("reputation");
        assertThat(slice.rowCount()).isEqualTo(2);
        Map<String, Object> reviewRow = slice.rows().get(0);
        assertThat(reviewRow).containsEntry("recordType", "REVIEW")
                .containsEntry("reviewNo", "R001")
                .containsEntry("reviewerRole", "GUARDIAN")
                .containsEntry("reviewerHash", FeedbackExportController.reviewerHash(
                        Review.ReviewerRole.GUARDIAN, 900L));
        assertThat(reviewRow).doesNotContainKeys("reviewerAccountId", "reviewerNo", "guardianNo");
        assertThat(reviewRow.get("reviewerHash").toString()).hasSize(16);
        Map<String, Object> snapshotRow = slice.rows().get(1);
        assertThat(snapshotRow).containsEntry("recordType", "CREDIT_SNAPSHOT")
                .containsEntry("score", 700)
                .containsEntry("feeTier", "T2");
        assertThat(slice.rows()).allSatisfy(row -> assertThat(row.keySet()).noneMatch(key -> {
            String lower = key.toLowerCase();
            // feeTier 是费率档位（非金额）；扫描金额/结算类字段
            return lower.contains("amount") || lower.contains("price") || lower.contains("platformfee")
                    || lower.contains("ledger") || lower.contains("settle");
        }));
        // feeTier 是费率档位而非金额；快照不得出现金额列
        assertThat(snapshotRow).doesNotContainKeys("unitPrice", "totalAmount", "platformFee");
    }

    @Test
    @DisplayName("教师不存在：404")
    void unknownTeacherNotFound() {
        Fixture f = new Fixture();
        when(f.teacherIdPort.findTeacherId("T404")).thenReturn(OptionalLong.empty());

        assertThatThrownBy(() -> f.controller.exportFeedback("T404", "TEACHER", TOKEN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    private static Review review() {
        return new Review(1L, "R001", "O001", "L001", 100L, Review.ReviewerRole.GUARDIAN, 900L,
                new ReviewScores(5, 4, 4, 5), "讲得很清楚", 10000, null, false,
                Review.ReviewStatus.PUBLISHED, Instant.parse("2026-12-03T10:00:00Z"));
    }

    /** 测试夹具。 */
    private static final class Fixture {
        final ReviewRepository reviewRepository = mock(ReviewRepository.class);
        final CreditLedgerRepository creditLedgerRepository = mock(CreditLedgerRepository.class);
        final TeacherIdPort teacherIdPort = mock(TeacherIdPort.class);
        final FeedbackExportController controller = new FeedbackExportController(
                reviewRepository, creditLedgerRepository, teacherIdPort, TOKEN);
    }
}
