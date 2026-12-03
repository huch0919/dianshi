package com.dianshi.reputation.audit;

import java.util.LinkedHashMap;
import java.util.Map;

import com.dianshi.reputation.domain.Review;
import com.dianshi.reputation.weight.ReviewWeightPolicy;

/**
 * 评价域审计组装辅助（T067，验收：每次权重下调与积分变动均有审计记录，含 {@code weight_reason}）。
 * <p>
 * 真正的落痕由 platform-common 的 {@code AuditAspect} 在以下用例
 * （标注 {@code @Audited}）成功返回 {@code AuditOutcome} 时写入 {@code audit_log}：
 * <ul>
 *   <li>{@code REVIEW_SUBMITTED}（评价提交）：after 含四维评分与初始权重；</li>
 *   <li>{@code REVIEW_WEIGHT_ADJUSTED}（权重调整）：before/after 含
 *       {@code weight_bps} 与 {@code weight_reason}（T069 三类降权分支命中即留痕）；</li>
 *   <li>{@code REVIEW_STATUS_CHANGED}（评价状态推进 PUBLISHED→HIDDEN/BLOCKED 等）：
 *       before/after 含 {@code status}；</li>
 *   <li>{@code CREDIT_EVENT_APPENDED}（积分事件追加，T070）：after 含
 *       {@code event_type}/{@code delta}/{@code source_no}（append-only，不可改）。</li>
 * </ul>
 * 本类只负责把领域对象组织为审计 before/after 值，风格照
 * {@code OrderAuditListener}（T043）。
 */
public final class ReputationAuditListener {

    private ReputationAuditListener() {
    }

    /** 评价提交审计 after 值：四维评分 + 初始权重 + 代评标记。 */
    public static Map<String, Object> afterReviewSubmitted(Review review) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("review_no", review.reviewNo());
        after.put("lesson_no", review.lessonNo());
        after.put("reviewer_role", review.reviewerRole().name());
        after.put("scores", review.scores().asMap());
        after.put("weight_bps", review.weightBps());
        after.put("proxy_flag", review.proxyFlag());
        return after;
    }

    /** 权重调整审计 before/after 值：weight_bps + weight_reason（含原因码）。 */
    public static Map<String, Object> weightBefore(int beforeBps, String beforeReason) {
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("weight_bps", beforeBps);
        before.put("weight_reason", beforeReason);
        return before;
    }

    public static Map<String, Object> weightAfter(int afterBps, String afterReason) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("weight_bps", afterBps);
        after.put("weight_reason", afterReason);
        return after;
    }

    /** 评价状态推进审计 before/after 值（status 变更留痕）。 */
    public static Map<String, Object> statusTransition(Review.ReviewStatus before, Review.ReviewStatus after) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("before_status", before.name());
        payload.put("after_status", after.name());
        return payload;
    }

    /** 权重决策审计 after 值（T069 判定结果留痕，含 10000 bps 全权重未命中场景）。 */
    public static Map<String, Object> afterWeightDecision(ReviewWeightPolicy.WeightDecision decision) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("weight_bps", decision.weightBps());
        after.put("weight_reason", decision.reason());
        return after;
    }
}
