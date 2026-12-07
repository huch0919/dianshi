package com.dianshi.reputation.audit;

import java.util.LinkedHashMap;
import java.util.Map;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.reputation.credit.CreditEvent;
import com.dianshi.reputation.domain.Review;
import com.dianshi.reputation.weight.ReviewWeightPolicy;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 评价域审计（T067，验收：每次权重下调与积分变动均有审计记录，含 {@code weight_reason}）。
 * <p>
 * 落痕动作（audit_log，只追加）：
 * <ul>
 *   <li>{@code REVIEW_SUBMITTED}：评价提交，after 含四维评分与初始权重；</li>
 *   <li>{@code REVIEW_WEIGHT_ADJUSTED}：权重下调，before/after 含 {@code weight_bps} 与
 *       {@code weight_reason}（T069 三类降权分支命中原因码）；</li>
 *   <li>{@code CREDIT_EVENT_APPENDED}：积分事件追加（T070），after 含
 *       {@code event_type}/{@code delta}/{@code source_no}；</li>
 *   <li>{@code REVIEW_STATUS_CHANGED}：评价状态推进（静态载荷辅助）。</li>
 * </ul>
 * 审计为旁路：写失败仅告警，不阻断评价与积分主流程。
 */
@Component
public class ReputationAuditListener {

    private static final Logger log = LoggerFactory.getLogger(ReputationAuditListener.class);
    private static final long SYSTEM_ACCOUNT = 0L;
    private static final String SYSTEM_ROLE = "SYSTEM";

    private final AuditLogWriter auditLogWriter;
    private final ObjectMapper objectMapper;

    public ReputationAuditListener(AuditLogWriter auditLogWriter, ObjectMapper objectMapper) {
        this.auditLogWriter = auditLogWriter;
        this.objectMapper = objectMapper;
    }

    /** 评价提交审计。 */
    public void reviewSubmitted(Review review) {
        append("REVIEW_SUBMITTED", review.reviewNo(), null, afterReviewSubmitted(review));
    }

    /** 权重调整审计（before/after 均含 weight_reason）。 */
    public void weightAdjusted(String reviewNo, int beforeBps, String beforeReason,
                               int afterBps, String afterReason) {
        append("REVIEW_WEIGHT_ADJUSTED", reviewNo,
                weightBefore(beforeBps, beforeReason), weightAfter(afterBps, afterReason));
    }

    /** 积分事件追加审计。 */
    public void creditAppended(CreditEvent event) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("event_no", event.eventNo());
        after.put("teacher_id", event.teacherId());
        after.put("event_type", event.eventType().name());
        after.put("source_no", event.sourceNo());
        after.put("delta", event.delta());
        append("CREDIT_EVENT_APPENDED", event.eventNo(), null, after);
    }

    private void append(String action, String targetNo, Map<String, Object> before, Map<String, Object> after) {
        try {
            auditLogWriter.append(SYSTEM_ACCOUNT, SYSTEM_ROLE, action, targetNo,
                    before == null ? null : objectMapper.writeValueAsString(before),
                    objectMapper.writeValueAsString(after),
                    null);
        } catch (JsonProcessingException ex) {
            log.warn("审计载荷序列化失败 action={} target={}", action, targetNo, ex);
        } catch (RuntimeException ex) {
            log.warn("审计写入失败（不阻断评价/积分主流程）action={} target={}", action, targetNo, ex);
        }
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
