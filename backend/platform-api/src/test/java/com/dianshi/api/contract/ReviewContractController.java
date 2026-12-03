package com.dianshi.platformapi.api.contract;

import java.util.Map;

import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.reputation.app.ReviewService;
import com.dianshi.reputation.domain.Review;
import com.dianshi.reputation.domain.ReviewScores;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 评价契约控制器（T064 契约测试夹具；生产路由由 platform-api 装配）。
 * <p>
 * 契约：POST /v1/reviews — 同课次同角色二次评价 409（一单一评）；
 * 缺 {@code punctuality} 等任一维度 422（四维缺一即非法）。
 */
public class ReviewContractController {

    private final ReviewService reviewService;

    public ReviewContractController(ReviewService reviewService) {
        this.reviewService = reviewService;
    }

    public ApiResult<ReviewView> submit(Review request, HttpServletRequest httpRequest) {
        try {
            Review saved = reviewService.submit(request, httpRequest.getHeader("Idempotency-Key"),
                    request.reviewerRole(), request.reviewerAccountId(), request.lessonNo());
            return ApiResult.ok(ReviewView.of(saved));
        } catch (BusinessException e) {
            return ApiResult.fail(e.errorCode(), e.getMessage());
        }
    }

    /** 响应视图（仅暴露对外字段，不暴露内部聚合维度）。 */
    public record ReviewView(String reviewNo, String lessonNo, String status) {
        public static ReviewView of(Review review) {
            return new ReviewView(review.reviewNo(), review.lessonNo(), review.status().name());
        }
    }
}

/**
 * 契约层四维评分校验（缺任一维度抛 IllegalArgumentException → 422）。
 */
final class ReviewScoresContract {

    private static final int MIN = 1;
    private static final int MAX = 5;
    private static final String[] DIMENSIONS = {"clarity", "patience", "effectiveness", "punctuality"};

    private final int clarity;
    private final int patience;
    private final int effectiveness;
    private final int punctuality;

    ReviewScoresContract(int clarity, int patience, int effectiveness, int punctuality) {
        validate(clarity, "clarity");
        validate(patience, "patience");
        validate(effectiveness, "effectiveness");
        validate(punctuality, "punctuality");
        this.clarity = clarity;
        this.patience = patience;
        this.effectiveness = effectiveness;
        this.punctuality = punctuality;
    }

    ReviewScoresContract(Map<String, Integer> scores) {
        for (String dimension : DIMENSIONS) {
            Integer value = scores.get(dimension);
            if (value == null) {
                throw new IllegalArgumentException("缺少评分维度：" + dimension);
            }
            validate(value, dimension);
        }
        this.clarity = scores.get("clarity");
        this.patience = scores.get("patience");
        this.effectiveness = scores.get("effectiveness");
        this.punctuality = scores.get("punctuality");
    }

    /** 透传四维实参到领域评分对象（非占位）。 */
    ReviewScores toScores() {
        return new ReviewScores(clarity, patience, effectiveness, punctuality);
    }

    private static void validate(int score, String dimension) {
        if (score < MIN || score > MAX) {
            throw new IllegalArgumentException(
                    "评分维度 " + dimension + " 必须在 " + MIN + "–" + MAX + " 之间，实际值：" + score);
        }
    }
}
