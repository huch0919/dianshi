package com.dianshi.ops.metrics;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 质量指标明细报告（T111）：每个指标给出分子、分母、比值与可下钻清单，并标注统计窗口。
 *
 * @param from                    统计窗口起点
 * @param to                      统计窗口终点
 * @param refundRate              退款率 = 退款订单数 ÷ 已支付订单数
 * @param noShowRateByParty       爽约率（按责任方分组，分母为该方可归属课次数）
 * @param disputeRate             纠纷率 = 纠纷数 ÷ 已完成订单数
 * @param firstConfirmSuccessRate 一次消课成功率
 */
public record QualityMetricsReport(
        Instant from,
        Instant to,
        Metric refundRate,
        Map<String, Metric> noShowRateByParty,
        Metric disputeRate,
        Metric firstConfirmSuccessRate) {

    /**
     * 单项指标。
     *
     * @param numerator   分子
     * @param denominator 分母
     * @param value       比值（分母为 0 时取 0）
     * @param items       下钻清单（订单号/课次号/纠纷号）
     */
    public record Metric(long numerator, long denominator, double value, List<String> items) {

        public static Metric of(long numerator, long denominator, List<String> items) {
            double value = denominator == 0 ? 0.0 : (double) numerator / denominator;
            return new Metric(numerator, denominator, value, List.copyOf(items));
        }
    }
}
