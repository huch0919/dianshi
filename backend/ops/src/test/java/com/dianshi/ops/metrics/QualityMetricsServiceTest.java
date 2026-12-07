package com.dianshi.ops.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T111 验收：每个指标给出分子、分母与统计窗口；退款率/爽约率（按责任方分组）/纠纷率/
 * 一次消课成功率口径正确，可下钻到对应清单。
 */
class QualityMetricsServiceTest {

    private static final Instant FROM = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");

    @Test
    @DisplayName("明细报告：分子/分母/窗口/下钻清单齐全")
    void reportExposesNumeratorDenominatorWindowAndDrillDown() {
        QualityMetricsService service = new QualityMetricsService(new FakeSignals(),
                Clock.fixed(NOW, ZoneOffset.UTC));

        QualityMetricsReport report = service.report(FROM);

        assertThat(report.from()).isEqualTo(FROM);
        assertThat(report.to()).isEqualTo(NOW);

        assertThat(report.refundRate().numerator()).isEqualTo(2);
        assertThat(report.refundRate().denominator()).isEqualTo(100);
        assertThat(report.refundRate().value()).isEqualTo(0.02);
        assertThat(report.refundRate().items()).containsExactly("O-REF-1", "O-REF-2");

        assertThat(report.noShowRateByParty()).containsKeys("GUARDIAN", "TEACHER", "PLATFORM");
        assertThat(report.noShowRateByParty().get("GUARDIAN").numerator()).isEqualTo(3);
        assertThat(report.noShowRateByParty().get("GUARDIAN").denominator()).isEqualTo(200);
        assertThat(report.noShowRateByParty().get("GUARDIAN").value()).isEqualTo(0.015);
        assertThat(report.noShowRateByParty().get("GUARDIAN").items())
                .containsExactly("L1", "L2", "L3");
        assertThat(report.noShowRateByParty().get("PLATFORM").value()).isZero();

        assertThat(report.disputeRate().numerator()).isEqualTo(5);
        assertThat(report.disputeRate().denominator()).isEqualTo(50);
        assertThat(report.disputeRate().value()).isEqualTo(0.1);
        assertThat(report.disputeRate().items()).hasSize(5);

        assertThat(report.firstConfirmSuccessRate().numerator()).isEqualTo(90);
        assertThat(report.firstConfirmSuccessRate().denominator()).isEqualTo(100);
        assertThat(report.firstConfirmSuccessRate().value()).isEqualTo(0.9);
        assertThat(report.firstConfirmSuccessRate().items()).hasSize(90);
    }

    @Test
    @DisplayName("看板投影（T088 同源）：口径与明细一致，分母为 0 时取 0")
    void currentMatchesReportAndHandlesZeroDenominator() {
        QualityMetricsService service = new QualityMetricsService(new FakeSignals(),
                Clock.fixed(NOW, ZoneOffset.UTC));

        QualityMetrics metrics = service.current(FROM);

        assertThat(metrics.orders()).isEqualTo(100);
        assertThat(metrics.refunds()).isEqualTo(2);
        assertThat(metrics.refundRate()).isEqualTo(0.02);
        assertThat(metrics.noShowByParty()).containsEntry("GUARDIAN", 3L)
                .containsEntry("TEACHER", 1L).containsEntry("PLATFORM", 0L);
        assertThat(metrics.disputeRate()).isEqualTo(0.1);
        assertThat(metrics.firstConfirmSuccessRate()).isEqualTo(0.9);

        QualityMetricsReport zero = new QualityMetricsService(new FakeSignals() {
            @Override
            public long paidOrders(Instant from, Instant to) {
                return 0;
            }
        }, Clock.fixed(NOW, ZoneOffset.UTC)).report(FROM);
        assertThat(zero.refundRate().value()).isZero();
    }

    /** 假事实源：退款 2/已支付 100、纠纷 5/完成 50、一次确认 90/完课 100。 */
    private static class FakeSignals implements QualityMetricsSignalPort {
        @Override
        public long paidOrders(Instant from, Instant to) {
            return 100;
        }

        @Override
        public List<String> refundedOrderNos(Instant from, Instant to) {
            return List.of("O-REF-1", "O-REF-2");
        }

        @Override
        public long noShowCount(String party, Instant from, Instant to) {
            return switch (party) {
                case "GUARDIAN" -> 3;
                case "TEACHER" -> 1;
                default -> 0;
            };
        }

        @Override
        public long attributableLessons(String party, Instant from, Instant to) {
            return 200;
        }

        @Override
        public List<String> noShowLessonNos(String party, Instant from, Instant to) {
            return switch (party) {
                case "GUARDIAN" -> List.of("L1", "L2", "L3");
                case "TEACHER" -> List.of("L4");
                default -> List.of();
            };
        }

        @Override
        public List<String> disputeNos(Instant from, Instant to) {
            return List.of("D1", "D2", "D3", "D4", "D5");
        }

        @Override
        public long completedOrders(Instant from, Instant to) {
            return 50;
        }

        @Override
        public long finishedLessons(Instant from, Instant to) {
            return 100;
        }

        @Override
        public List<String> firstConfirmSuccessLessonNos(Instant from, Instant to) {
            return java.util.stream.IntStream.range(0, 90).mapToObj(i -> "OK-L" + i).toList();
        }

        @Override
        public List<String> noShowParties() {
            return List.of("GUARDIAN", "TEACHER", "PLATFORM");
        }
    }
}
