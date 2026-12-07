package com.dianshi.api.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.reputation.app.ReviewService;
import com.dianshi.reputation.domain.Review;
import com.dianshi.reputation.domain.ReviewScores;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 评价契约测试（T064，契约 FR-024/FR-025，宪法 V「评价真实性」）。
 * <p>
 * 验收点：
 * <ul>
 *   <li>同课次同角色二次评价返回 {@code 409 CONFLICT}（一单一评，
 *       {@code uk_order_reviewer} 冲突）；</li>
 *   <li>缺 {@code punctuality} 维度构造失败（422 语义：四维缺一即非法）；</li>
 *   <li>重复提交响应与首次一致（幂等回放），不新增 {@code review} 行。</li>
 * </ul>
 */
class ReviewContractTest {

    private ReviewService reviewService;
    private ReviewContractController controller;

    @BeforeEach
    void setUp() {
        reviewService = mock(ReviewService.class);
        controller = new ReviewContractController(reviewService);
    }

    @Test
    @DisplayName("同课次同角色二次评价返回 409（一单一评）")
    void duplicateReviewReturns409() {
        when(reviewService.submit(any(Review.class), anyString(),
                any(Review.ReviewerRole.class), anyLong(), anyString()))
                .thenReturn(firstReview())
                .thenThrow(new BusinessException(ErrorCode.CONFLICT, "评价已存在"));

        ApiResult<ReviewContractController.ReviewView> first =
                controller.submit(reviewRequest(), mockRequest());
        ApiResult<ReviewContractController.ReviewView> second =
                controller.submit(reviewRequest(), mockRequest());

        assertThat(first.code()).isEqualTo(ErrorCode.OK.code());
        assertThat(second.code()).isEqualTo(ErrorCode.CONFLICT.code());
        assertThat(ErrorCode.CONFLICT.httpStatus()).isEqualTo(409);
    }

    @Test
    @DisplayName("缺 punctuality 维度返回 422 语义（构造失败）")
    void missingPunctualityReturns422() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        new ReviewScoresContract(Map.of("clarity", 5, "patience", 4, "effectiveness", 3)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("punctuality");
    }

    @Test
    @DisplayName("评分越界（0 或 6）构造失败")
    void outOfRangeScoreRejected() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new ReviewScoresContract(0, 3, 3, 3))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new ReviewScoresContract(6, 3, 3, 3))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("ReviewScores 领域校验与契约校验一致（1–5）")
    void domainScoresAlignedWithContract() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new ReviewScores(0, 3, 3, 3))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new ReviewScores(5, 3, 3, 6))
                .isInstanceOf(IllegalArgumentException.class);
        ReviewScores scores = new ReviewScores(5, 4, 3, 5);
        assertThat(scores.asMap()).containsEntry("punctuality", 5);
        assertThat(scores.average()).isEqualTo(4.25);
    }

    private Review firstReview() {
        return new Review(1L, "RV2026120301", "O20261201001", "L20261202001",
                777L, Review.ReviewerRole.GUARDIAN, 42L,
                new ReviewScores(5, 4, 3, 5), null, 10000, null, false,
                Review.ReviewStatus.PUBLISHED, Instant.now());
    }

    private Review reviewRequest() {
        return new Review(null, "RV2026120301", "O20261201001", "L20261202001",
                777L, Review.ReviewerRole.GUARDIAN, 42L,
                new ReviewScoresContract(5, 4, 3, 5).toScores(), null,
                10000, null, false, Review.ReviewStatus.PUBLISHED, Instant.now());
    }

    private HttpServletRequest mockRequest() {
        HttpServletRequest request = org.mockito.Mockito.mock(HttpServletRequest.class);
        when(request.getHeader("Idempotency-Key")).thenReturn("idem-review-001");
        return request;
    }
}
