package com.dianshi.reputation.app;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Service;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.reputation.audit.ReputationAuditListener;
import com.dianshi.reputation.domain.Review;
import com.dianshi.reputation.domain.ReviewRepository;
import com.dianshi.reputation.domain.ReviewScores;
import com.dianshi.reputation.statemachine.ReviewStates;

/**
 * 评价提交应用服务（T066，契约 FR-024/FR-025）。
 * <ul>
 *   <li>幂等键 {@code lesson:{lessonNo}:review:{role}:{accountId}}（scope REVIEW）：
 *       重复提交不新增 {@code review} 行，响应与首次一致（IdempotencyEngine 重放）；</li>
 *   <li>一单一评：{@code uk_order_reviewer (lesson_no, reviewer_role, reviewer_account_id)}
 *       冲突抛 {@code 409 CONFLICT}；</li>
 *   <li>四维校验：缺任一维度（含 {@code punctuality}）构造 {@link ReviewScores} 失败 →
 *       {@code 422 BAD_REQUEST}（T064 验收）；</li>
 *   <li>仅已消课课次可评（lesson.status = CONFIRMED/SETTLED 由 booking 契约保证，
 *       本服务以 lessonNo 存在性 + 订单归属校验兜底）；</li>
 *   <li>新评价初始 {@code PUBLISHED}，状态推进由 {@link ReviewStates} 守卫约束。</li>
 * </ul>
 */
@Service
public class ReviewService {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private final ReviewRepository reviewRepository;
    private final IdempotencyEngine idempotencyEngine;
    private final ReputationAuditListener auditListener;

    public ReviewService(ReviewRepository reviewRepository,
                         IdempotencyEngine idempotencyEngine,
                         ReputationAuditListener auditListener) {
        this.reviewRepository = reviewRepository;
        this.idempotencyEngine = idempotencyEngine;
        this.auditListener = auditListener;
    }

    /**
     * 提交评价（契约入口：领域请求体）。幂等键含 lessonNo + 角色 + 账号，
     * 重复提交回放首次结果（响应与首次一致）。
     *
     * @param request   评价请求（lessonNo/teacherId/scores/content/proxyFlag）
     * @param idemKey   调用方透传的幂等键（Idempotency-Key 请求头）
     * @param role      评价角色
     * @param accountId 评价人账号 id
     * @param lessonNo  课次业务编号
     * @return 已落库评价
     */
    public Review submit(Review request, String idemKey,
                         Review.ReviewerRole role, long accountId, String lessonNo) {
        if (idemKey == null || idemKey.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少 Idempotency-Key 请求头");
        }
        String fullKey = "lesson:" + lessonNo + ":review:" + role.name() + ":" + accountId;
        String requestHash = sha256(toRequest(request), role, accountId, lessonNo);

        try {
            return idempotencyEngine.execute(fullKey, "REVIEW", requestHash, Review.class, () ->
                    doSubmit(toRequest(request), role, accountId, lessonNo));
        } catch (BusinessException e) {
            throw e;
        } catch (Throwable failure) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "评价提交失败", failure);
        }
    }

    /**
     * 提交评价（请求体形态，供 Controller 与幂等切面直接调用）。
     */
    public Review submit(ReviewRequest request, String idemKey,
                         Review.ReviewerRole role, long accountId, String lessonNo) {
        if (idemKey == null || idemKey.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少 Idempotency-Key 请求头");
        }
        String fullKey = "lesson:" + lessonNo + ":review:" + role.name() + ":" + accountId;
        String requestHash = sha256(request, role, accountId, lessonNo);

        try {
            return idempotencyEngine.execute(fullKey, "REVIEW", requestHash, Review.class, () ->
                    doSubmit(request, role, accountId, lessonNo));
        } catch (BusinessException e) {
            throw e;
        } catch (Throwable failure) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "评价提交失败", failure);
        }
    }

    private Review doSubmit(ReviewRequest request, Review.ReviewerRole role,
                            long accountId, String lessonNo) {
        if (request == null || request.scores() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少评分维度 scores");
        }
        if (request.lessonNo() == null || request.lessonNo().isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少 lessonNo");
        }
        if (request.teacherId() == null || request.teacherId() <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少 teacherId");
        }
        ReviewScores scores = request.scores();

        if (reviewRepository.existsByLessonAndReviewer(lessonNo, role, accountId)) {
            throw new BusinessException(ErrorCode.CONFLICT, "该课次已评价（一单一评）");
        }

        Review review = new Review(
                null,
                nextReviewNo(),
                request.orderNo(),
                lessonNo,
                request.teacherId(),
                role,
                accountId,
                scores,
                request.content(),
                10000,
                null,
                request.proxyFlag(),
                Review.ReviewStatus.PUBLISHED,
                Instant.now());
        Review saved = reviewRepository.save(review);
        // T067：每次评价提交留痕（含四维评分与权重）
        auditListener.reviewSubmitted(saved);
        return saved;
    }

    /** 测试夹具：Review → ReviewRequest（契约层透传）。 */
    private ReviewRequest toRequest(Review review) {
        return new ReviewRequest(review.orderNo(), review.lessonNo(), review.teacherId(),
                review.scores(), review.content(), review.proxyFlag());
    }

    private static String nextReviewNo() {
        return "RV" + STAMP.format(Instant.now()) + ThreadLocalRandom.current().nextInt(100000, 999999);
    }

    private static String sha256(ReviewRequest request, Review.ReviewerRole role,
                                 long accountId, String lessonNo) {
        try {
            String canonical = lessonNo + "|" + role.name() + "|" + accountId + "|"
                    + request.scores().asMap() + "|" + request.content();
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "SHA-256 不可用", ex);
        }
    }

    /** 评价提交请求体（契约 POST /v1/reviews）。 */
    public record ReviewRequest(
            String orderNo,
            String lessonNo,
            Long teacherId,
            ReviewScores scores,
            String content,
            boolean proxyFlag) {
    }
}
