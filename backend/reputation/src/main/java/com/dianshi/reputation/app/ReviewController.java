package com.dianshi.reputation.app;

import java.util.LinkedHashMap;
import java.util.Map;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.reputation.domain.Review;
import com.dianshi.reputation.domain.ReviewScores;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 消课后评价接口（契约 POST /v1/orders/{orderNo}/lessons/{lessonNo}/reviews，201）。
 * <p>一单一评：同课次同角色重复提交 409；四维评分缺项 422。</p>
 */
@RestController
public class ReviewController {

    private final ReviewService reviewService;
    private final LessonContextPort lessonContextPort;

    public ReviewController(ReviewService reviewService, LessonContextPort lessonContextPort) {
        this.reviewService = reviewService;
        this.lessonContextPort = lessonContextPort;
    }

    @PostMapping("/v1/orders/{orderNo}/lessons/{lessonNo}/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<Map<String, Object>> reviewLesson(
            @PathVariable String orderNo,
            @PathVariable String lessonNo,
            @RequestBody LessonReviewCreate command,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        LessonContextPort.LessonContext context = lessonContextPort.byLessonNo(lessonNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "课次不存在：" + lessonNo));
        if (!context.orderNo().equals(orderNo)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "课次不属于该订单");
        }
        if (context.guardianAccountId() != accountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权评价他人课次");
        }
        Review.ReviewerRole role = parseRole(command.reviewerRole());
        ReviewService.ReviewRequest request = new ReviewService.ReviewRequest(
                orderNo, lessonNo, context.teacherId(),
                new ReviewScores(command.scores().clarity(), command.scores().patience(),
                        command.scores().effectiveness(), command.scores().punctuality()),
                command.content(), Boolean.TRUE.equals(command.proxyByGuardian()));
        Review saved = reviewService.submit(request, idempotencyKey, role, accountId, lessonNo);
        return ApiResult.ok(view(saved));
    }

    private static Review.ReviewerRole parseRole(String role) {
        if ("GUARDIAN".equals(role) || "STUDENT".equals(role)) {
            return Review.ReviewerRole.valueOf(role);
        }
        throw new BusinessException(ErrorCode.BAD_REQUEST, "reviewerRole 仅支持 GUARDIAN/STUDENT");
    }

    private static Map<String, Object> view(Review review) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reviewNo", review.reviewNo());
        body.put("orderNo", review.orderNo());
        body.put("lessonNo", review.lessonNo());
        body.put("reviewerRole", review.reviewerRole().name());
        body.put("scores", review.scores().asMap());
        body.put("content", review.content());
        body.put("weightBps", review.weightBps());
        body.put("proxyFlag", review.proxyFlag());
        body.put("status", review.status().name());
        body.put("createdAt", review.createdAt());
        return body;
    }

    /** 评价请求体（契约 LessonReviewCreate）。 */
    public record LessonReviewCreate(String reviewerRole, Scores scores, String content,
                                     Boolean proxyByGuardian) {
    }

    /** 四维评分。 */
    public record Scores(int clarity, int patience, int effectiveness, int punctuality) {
    }
}
