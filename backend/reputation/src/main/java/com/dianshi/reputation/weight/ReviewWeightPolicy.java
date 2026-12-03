package com.dianshi.reputation.weight;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.dianshi.reputation.domain.Review;

/**
 * 防刷权重规则（T069，契约 review.weight_bps 0–10000 bps，宪法 V + risk A5）。
 * <p>
 * 三类降权分支按序判定，命中即降权并写原因码（data-model §9 weight_reason）：
 * <ol>
 *   <li><b>无履约历史</b>（{@code NO_FULFILLMENT}）：评价时课次未消课（lesson.status
 *       非 CONFIRMED/SETTLED），权重 0 bps（完全不计入教师聚合与积分）；</li>
 *   <li><b>关系链互评</b>（{@code RELATED_PARTY}）：评价人与被评教师存在同监护账号关联
 *       （guardian account 下既挂学生又挂教师），权重 2000 bps；</li>
 *   <li><b>同设备指纹</b>（{@code SAME_DEVICE}）：家长端与学生端共用同一
 *       {@code pii_device_fingerprint}，权重 2000 bps。</li>
 * </ol>
 * 判定优先级：NO_FULFILLMENT &gt; RELATED_PARTY &gt; SAME_DEVICE（权重越低优先级越高）。
 * 全部未命中保持默认 10000 bps（全权重），reason 为空。
 */
@Component
public class ReviewWeightPolicy {

    /** 关系链互评降权权重（2000 bps，契约 risk A5 验收值）。 */
    public static final int RELATED_PARTY_WEIGHT_BPS = 2000;

    /** 同设备降权权重（2000 bps）。 */
    public static final int SAME_DEVICE_WEIGHT_BPS = 2000;

    /** 无履约历史权重（0 bps，完全不计分）。 */
    public static final int NO_FULFILLMENT_WEIGHT_BPS = 0;

    private final ReviewRiskSignalProvider signalProvider;

    public ReviewWeightPolicy(ReviewRiskSignalProvider signalProvider) {
        this.signalProvider = signalProvider;
    }

    /**
     * 判定评价权重。返回权重与原因码；未命中返回 10000 bps + 空 reason。
     *
     * @param lessonNo        课次编号（判定履约状态）
     * @param reviewerRole    评价角色
     * @param reviewerAccountId 评价人账号
     * @param teacherId       被评教师
     * @return 权重判定结果
     */
    public WeightDecision evaluate(String lessonNo,
                                   Review.ReviewerRole reviewerRole,
                                   long reviewerAccountId,
                                   long teacherId) {
        // 1. 无履约历史（课次未消课）：0 bps，完全不计分
        if (!signalProvider.hasFulfilledLesson(lessonNo)) {
            return new WeightDecision(NO_FULFILLMENT_WEIGHT_BPS,
                    ReviewWeightReason.NO_FULFILLMENT.name());
        }
        // 2. 关系链互评（同监护账号下的师生对）：2000 bps
        if (signalProvider.isRelatedParty(reviewerAccountId, teacherId)) {
            return new WeightDecision(RELATED_PARTY_WEIGHT_BPS,
                    ReviewWeightReason.RELATED_PARTY.name());
        }
        // 3. 同设备指纹（家长/学生共用设备）：2000 bps
        if (signalProvider.sharesDevice(reviewerAccountId, teacherId)) {
            return new WeightDecision(SAME_DEVICE_WEIGHT_BPS,
                    ReviewWeightReason.SAME_DEVICE.name());
        }
        // 默认全权重
        return new WeightDecision(10000, null);
    }

    /** 权重判定结果。 */
    public record WeightDecision(int weightBps, String reason) {

        public Optional<String> reasonOrNull() {
            return Optional.ofNullable(reason);
        }
    }
}
