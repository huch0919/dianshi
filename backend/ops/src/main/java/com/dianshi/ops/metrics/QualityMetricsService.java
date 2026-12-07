package com.dianshi.ops.metrics;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 质量指标计算（T111，FR-039 / US9 场景 5）：
 * <ul>
 *   <li>退款率 = 退款订单数 ÷ 已支付订单数；</li>
 *   <li>爽约率按 {@code no_show_party} 分组（GUARDIAN/TEACHER/PLATFORM），
 *       分母为该责任方可归属课次数；</li>
 *   <li>纠纷率 = 纠纷数 ÷ 已完成订单数；</li>
 *   <li>一次消课成功率 = 截止前一次确认的课次数 ÷ 已完课课次数；</li>
 *   <li>指标只读，{@link QualityMetricsReport} 携带分子、分母、窗口与下钻清单。</li>
 * </ul>
 * 指标按查询时点实时聚合，退款/纠纷状态变更在下一次读取即反映（≤ 1 分钟，看板轮询周期）。
 */
@Service
public class QualityMetricsService implements QualityMetricsPort {

    private final QualityMetricsSignalPort signalPort;
    private final Clock clock;

    @Autowired
    public QualityMetricsService(QualityMetricsSignalPort signalPort) {
        this(signalPort, Clock.systemUTC());
    }

    QualityMetricsService(QualityMetricsSignalPort signalPort, Clock clock) {
        this.signalPort = signalPort;
        this.clock = clock;
    }

    /** 明细报告（分子/分母/窗口/下钻清单）。 */
    public QualityMetricsReport report(Instant from) {
        Instant to = clock.instant();
        List<String> refunded = signalPort.refundedOrderNos(from, to);
        QualityMetricsReport.Metric refundRate =
                QualityMetricsReport.Metric.of(refunded.size(), signalPort.paidOrders(from, to), refunded);

        Map<String, QualityMetricsReport.Metric> noShow = new LinkedHashMap<>();
        for (String party : signalPort.noShowParties()) {
            List<String> lessons = signalPort.noShowLessonNos(party, from, to);
            noShow.put(party, QualityMetricsReport.Metric.of(lessons.size(),
                    signalPort.attributableLessons(party, from, to), lessons));
        }

        List<String> disputes = signalPort.disputeNos(from, to);
        QualityMetricsReport.Metric disputeRate = QualityMetricsReport.Metric.of(
                disputes.size(), signalPort.completedOrders(from, to), disputes);

        List<String> confirmed = signalPort.firstConfirmSuccessLessonNos(from, to);
        QualityMetricsReport.Metric firstConfirm = QualityMetricsReport.Metric.of(
                confirmed.size(), signalPort.finishedLessons(from, to), confirmed);

        return new QualityMetricsReport(from, to, refundRate, noShow, disputeRate, firstConfirm);
    }

    /** 异常评价看板使用的同源投影（T088）。 */
    @Override
    public QualityMetrics current(Instant since) {
        QualityMetricsReport report = report(since);
        Map<String, Long> noShowCounts = new LinkedHashMap<>();
        Map<String, Double> noShowRates = new LinkedHashMap<>();
        for (Map.Entry<String, QualityMetricsReport.Metric> entry : report.noShowRateByParty().entrySet()) {
            noShowCounts.put(entry.getKey(), entry.getValue().numerator());
            noShowRates.put(entry.getKey(), entry.getValue().value());
        }
        long disputes = report.disputeRate().numerator();
        return new QualityMetrics(
                report.refundRate().denominator(),
                report.refundRate().numerator(),
                noShowCounts,
                disputes,
                report.refundRate().value(),
                noShowRates,
                report.disputeRate().value(),
                report.firstConfirmSuccessRate().value());
    }
}
