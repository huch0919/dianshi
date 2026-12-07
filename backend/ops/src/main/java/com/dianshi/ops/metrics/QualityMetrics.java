package com.dianshi.ops.metrics;

import java.util.Map;

/**
 * 质量指标口径（T111 定义，T088 看板复用）：退款率、爽约率（按责任方分组）、纠纷率、
 * 一次消课成功率。所有比率取值 0..1。
 *
 * @param orders                统计窗口订单数
 * @param refunds               退款订单数
 * @param noShowByParty         爽约次数（GUARDIAN/TEACHER/PLATFORM）
 * @param disputes              纠纷数
 * @param refundRate            退款率 = refunds / orders
 * @param noShowRateByParty     爽约率（分母为订单数）
 * @param disputeRate           纠纷率 = disputes / orders
 * @param firstConfirmSuccessRate 一次消课成功率
 */
public record QualityMetrics(
        long orders,
        long refunds,
        Map<String, Long> noShowByParty,
        long disputes,
        double refundRate,
        Map<String, Double> noShowRateByParty,
        double disputeRate,
        double firstConfirmSuccessRate) {
}
