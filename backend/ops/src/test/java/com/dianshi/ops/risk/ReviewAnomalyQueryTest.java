package com.dianshi.ops.risk;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.ops.metrics.QualityMetrics;
import com.dianshi.ops.metrics.QualityMetricsPort;

/**
 * T088 验收：构造 3 条同设备评价后清单命中并展示判定依据；
 * 看板同时展示退款率、爽约率（按责任方分组）与纠纷率，口径与 T111 质量指标定义一致。
 */
class ReviewAnomalyQueryTest {

    private static final Instant BASE = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    @DisplayName("3 条同设备评价 → DEVICE_CLUSTER 命中并给出依据")
    void deviceClusterDetected() {
        List<ReviewSignalPort.ReviewSignal> signals = List.of(
                signal("RV1", "DEV-9", false, true),
                signal("RV2", "DEV-9", false, true),
                signal("RV3", "DEV-9", false, true),
                signal("RV4", "DEV-1", false, true));
        ReviewAnomalyQuery query = new ReviewAnomalyQuery(
                since -> signals, since -> metrics());

        ReviewAnomalyQuery.AnomalyDashboard dashboard = query.dashboard(BASE);

        assertThat(dashboard.anomalies()).hasSize(1);
        ReviewAnomalyQuery.AnomalyItem item = dashboard.anomalies().get(0);
        assertThat(item.category()).isEqualTo(ReviewAnomalyQuery.AnomalyCategory.DEVICE_CLUSTER);
        assertThat(item.reviewNos()).containsExactly("RV1", "RV2", "RV3");
        assertThat(item.basis()).contains("同一设备 3 条评价").contains("DEV-9");
    }

    @Test
    @DisplayName("2 条同设备不构成集中评分")
    void belowThresholdNoCluster() {
        ReviewAnomalyQuery query = new ReviewAnomalyQuery(
                since -> List.of(signal("RV1", "DEV-9", false, true), signal("RV2", "DEV-9", false, true)),
                since -> metrics());

        assertThat(query.dashboard(BASE).anomalies()).isEmpty();
    }

    @Test
    @DisplayName("亲属交易与无履约评价逐条命中")
    void relatedPartyAndNoFulfillmentDetected() {
        ReviewAnomalyQuery query = new ReviewAnomalyQuery(
                since -> List.of(signal("RV5", "DEV-1", true, true), signal("RV6", "DEV-2", false, false)),
                since -> metrics());

        List<ReviewAnomalyQuery.AnomalyItem> anomalies = query.dashboard(BASE).anomalies();

        assertThat(anomalies).extracting(ReviewAnomalyQuery.AnomalyItem::category)
                .containsExactlyInAnyOrder(ReviewAnomalyQuery.AnomalyCategory.RELATED_PARTY,
                        ReviewAnomalyQuery.AnomalyCategory.NO_FULFILLMENT);
        assertThat(anomalies).extracting(ReviewAnomalyQuery.AnomalyItem::basis)
                .allMatch(basis -> !basis.isBlank());
    }

    @Test
    @DisplayName("看板指标直接取 T111 同源端口（含爽约率按责任方分组）")
    void metricsFromSharedPort() {
        QualityMetrics metrics = metrics();
        ReviewAnomalyQuery query = new ReviewAnomalyQuery(since -> List.of(), since -> metrics);

        ReviewAnomalyQuery.AnomalyDashboard dashboard = query.dashboard(BASE);

        assertThat(dashboard.metrics()).isSameAs(metrics);
        assertThat(dashboard.metrics().refundRate()).isEqualTo(0.05);
        assertThat(dashboard.metrics().noShowRateByParty()).containsKeys("GUARDIAN", "TEACHER", "PLATFORM");
        assertThat(dashboard.metrics().disputeRate()).isEqualTo(0.02);
    }

    private static ReviewSignalPort.ReviewSignal signal(String reviewNo, String device,
                                                        boolean related, boolean fulfilled) {
        return new ReviewSignalPort.ReviewSignal(reviewNo, "T001", 42L, device, related, fulfilled, BASE);
    }

    private static QualityMetrics metrics() {
        return new QualityMetrics(100, 5,
                Map.of("GUARDIAN", 3L, "TEACHER", 1L, "PLATFORM", 0L),
                2, 0.05,
                Map.of("GUARDIAN", 0.03, "TEACHER", 0.01, "PLATFORM", 0.0),
                0.02, 0.96);
    }
}
