package com.dianshi.ops.risk;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.dianshi.ops.metrics.QualityMetrics;
import com.dianshi.ops.metrics.QualityMetricsPort;

/**
 * 异常评价看板（T088，US9 场景 1/5、FR-039、risk A5）：
 * <ul>
 *   <li><b>同设备集中评分</b>：同一设备指纹下评价数达到阈值（3）即命中，列出评价编号与设备；</li>
 *   <li><b>亲属交易</b>：关系链互评逐条命中；</li>
 *   <li><b>无履约评价</b>：评价对应课次未履约的逐条命中；</li>
 *   <li>同时返回 {@link QualityMetrics}（退款率/爽约率按责任方分组/纠纷率/一次消课成功率），
 *       口径与 T111 同源（{@link QualityMetricsPort}），看板不做二次计算。</li>
 * </ul>
 */
@Service
public class ReviewAnomalyQuery {

    /** 同设备集中评分阈值。 */
    public static final int DEVICE_CLUSTER_THRESHOLD = 3;

    private final ReviewSignalPort reviewSignalPort;
    private final QualityMetricsPort qualityMetricsPort;

    public ReviewAnomalyQuery(ReviewSignalPort reviewSignalPort, QualityMetricsPort qualityMetricsPort) {
        this.reviewSignalPort = reviewSignalPort;
        this.qualityMetricsPort = qualityMetricsPort;
    }

    /**
     * 生成异常评价看板。
     *
     * @param since 统计窗口起点
     * @return 异常清单 + 质量指标
     */
    public AnomalyDashboard dashboard(Instant since) {
        List<ReviewSignalPort.ReviewSignal> signals = reviewSignalPort.recentReviews(since);
        List<AnomalyItem> anomalies = new ArrayList<>();

        Map<String, List<ReviewSignalPort.ReviewSignal>> byDevice = new LinkedHashMap<>();
        for (ReviewSignalPort.ReviewSignal signal : signals) {
            if (signal.deviceId() != null && !signal.deviceId().isBlank()) {
                byDevice.computeIfAbsent(signal.deviceId(), key -> new ArrayList<>()).add(signal);
            }
        }
        for (Map.Entry<String, List<ReviewSignalPort.ReviewSignal>> entry : byDevice.entrySet()) {
            if (entry.getValue().size() >= DEVICE_CLUSTER_THRESHOLD) {
                List<String> reviewNos = entry.getValue().stream()
                        .map(ReviewSignalPort.ReviewSignal::reviewNo).toList();
                anomalies.add(new AnomalyItem(AnomalyCategory.DEVICE_CLUSTER, reviewNos,
                        "同一设备 " + entry.getValue().size() + " 条评价（device=" + entry.getKey() + "）"));
            }
        }

        for (ReviewSignalPort.ReviewSignal signal : signals) {
            if (signal.relatedParty()) {
                anomalies.add(new AnomalyItem(AnomalyCategory.RELATED_PARTY, List.of(signal.reviewNo()),
                        "关系链互评：评价人账号 " + signal.reviewerAccountId() + " 与教师 " + signal.teacherNo()));
            }
            if (!signal.fulfilled()) {
                anomalies.add(new AnomalyItem(AnomalyCategory.NO_FULFILLMENT, List.of(signal.reviewNo()),
                        "无履约评价：课次未履约即评价（教师 " + signal.teacherNo() + "）"));
            }
        }

        return new AnomalyDashboard(List.copyOf(anomalies), qualityMetricsPort.current(since));
    }

    /** 异常类别。 */
    public enum AnomalyCategory {
        DEVICE_CLUSTER, RELATED_PARTY, NO_FULFILLMENT
    }

    /**
     * 异常项（展示判定依据）。
     *
     * @param category  类别
     * @param reviewNos 涉及评价编号
     * @param basis     判定依据（人可读）
     */
    public record AnomalyItem(AnomalyCategory category, List<String> reviewNos, String basis) {
    }

    /**
     * 看板结果。
     *
     * @param anomalies 异常清单
     * @param metrics   同源质量指标
     */
    public record AnomalyDashboard(List<AnomalyItem> anomalies, QualityMetrics metrics) {
    }
}
