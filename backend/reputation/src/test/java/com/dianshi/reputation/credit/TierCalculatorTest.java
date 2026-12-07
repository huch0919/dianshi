package com.dianshi.reputation.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 权益换算 / 档位计算专项测试（T071，验收：
 * 档位仅在次月 1 日变更；已成交订单 {@code fee_tier} 不变；兑换档位只作用于生效期内新订单，
 * 到期回落且不回溯）。
 * <p>
 * 纯函数测试，无需数据库：{@code mvn -pl reputation test -Dtest=TierCalculatorTest}。
 */
class TierCalculatorTest {

    private static final Instant NOW = Instant.parse("2026-06-15T08:30:00Z");

    @Test
    @DisplayName("基准档位阈值：<20 T1，20..49 T2，≥50 T3")
    void baseTierThresholds() {
        assertThat(TierCalculator.baseTierOf(0)).isEqualTo("T1");
        assertThat(TierCalculator.baseTierOf(19)).isEqualTo("T1");
        assertThat(TierCalculator.baseTierOf(20)).isEqualTo("T2");
        assertThat(TierCalculator.baseTierOf(49)).isEqualTo("T2");
        assertThat(TierCalculator.baseTierOf(50)).isEqualTo("T3");
        assertThat(TierCalculator.baseTierOf(120)).isEqualTo("T3");
    }

    @Test
    @DisplayName("档位变更仅在次月 1 日 00:00:00Z 生效")
    void tierChangeEffectiveNextMonthStart() {
        assertThat(TierCalculator.nextTierEffectiveAt(NOW))
                .isEqualTo(Instant.parse("2026-07-01T00:00:00Z"));
        // 跨年：12/31 → 次年 1/1
        assertThat(TierCalculator.nextTierEffectiveAt(Instant.parse("2026-12-31T23:59:59Z")))
                .isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
        // 月末：1/31 → 2/1
        assertThat(TierCalculator.nextTierEffectiveAt(Instant.parse("2027-01-31T10:00:00Z")))
                .isEqualTo(Instant.parse("2027-02-01T00:00:00Z"));
    }

    @Test
    @DisplayName("月度变更：档位不变返回 empty，变化则生成次月生效记录")
    void monthlyChangeOnlyWhenTierChanges() {
        assertThat(TierCalculator.monthlyChange("T2", 30, NOW)).isEmpty();

        Optional<TierCalculator.TierChange> up = TierCalculator.monthlyChange("T1", 50, NOW);
        assertThat(up).isPresent();
        assertThat(up.get().fromTier()).isEqualTo("T1");
        assertThat(up.get().toTier()).isEqualTo("T3");
        assertThat(up.get().effectiveAt()).isEqualTo(Instant.parse("2026-07-01T00:00:00Z"));

        Optional<TierCalculator.TierChange> down = TierCalculator.monthlyChange("T3", 5, NOW);
        assertThat(down).isPresent();
        assertThat(down.get().fromTier()).isEqualTo("T3");
        assertThat(down.get().toTier()).isEqualTo("T1");
    }

    @Test
    @DisplayName("变更生效前沿用当前档，生效起切换；降档同样不回溯")
    void effectiveBaseTierRespectsEffectiveAt() {
        TierCalculator.TierChange up =
                new TierCalculator.TierChange("T1", "T2", Instant.parse("2026-07-01T00:00:00Z"));

        assertThat(TierCalculator.effectiveBaseTier("T1", up, Instant.parse("2026-06-30T23:59:59Z")))
                .isEqualTo("T1"); // 生效前
        assertThat(TierCalculator.effectiveBaseTier("T1", up, Instant.parse("2026-07-01T00:00:00Z")))
                .isEqualTo("T2"); // 生效时点起
        assertThat(TierCalculator.effectiveBaseTier("T1", up, Instant.parse("2026-08-01T00:00:00Z")))
                .isEqualTo("T2");

        // 降档：生效前仍为 T3（不能按「前一档」错算成 T2）
        TierCalculator.TierChange down =
                new TierCalculator.TierChange("T3", "T1", Instant.parse("2026-07-01T00:00:00Z"));
        assertThat(TierCalculator.effectiveBaseTier("T3", down, Instant.parse("2026-06-20T00:00:00Z")))
                .isEqualTo("T3");
        assertThat(TierCalculator.effectiveBaseTier("T3", down, Instant.parse("2026-07-02T00:00:00Z")))
                .isEqualTo("T1");
    }

    @Test
    @DisplayName("新订单无权益：直接使用基准档")
    void newOrderWithoutBenefitUsesBaseTier() {
        assertThat(TierCalculator.tierForNewOrder("T2", null, null, NOW)).isEqualTo("T2");
        assertThat(TierCalculator.tierForNewOrder("T2", "  ", NOW, NOW)).isEqualTo("T2");
    }

    @Test
    @DisplayName("新订单兑换档位：生效期内提升一档，到期回落且不回溯")
    void newOrderBenefitWithinWindowThenFallsBack() {
        Instant expiresAt = Instant.parse("2026-07-01T00:00:00Z");

        // 生效期内：T1 权益档 T2 覆盖基准 T1，新订单用 T2
        assertThat(TierCalculator.tierForNewOrder("T1", "T2", expiresAt, NOW)).isEqualTo("T2");
        // 生效期内：基准已升到 T2，权益档 T2 不降档，仍 T2
        assertThat(TierCalculator.tierForNewOrder("T2", "T2", expiresAt, NOW)).isEqualTo("T2");
        // 到期时点起回落基准档，不回溯
        assertThat(TierCalculator.tierForNewOrder("T1", "T2", expiresAt, expiresAt)).isEqualTo("T1");
        assertThat(TierCalculator.tierForNewOrder("T1", "T2", expiresAt,
                Instant.parse("2026-07-15T00:00:00Z"))).isEqualTo("T1");
    }

    @Test
    @DisplayName("兑换档位封顶 T3：T3 再提升仍为 T3")
    void boostCappedAtT3() {
        assertThat(TierCalculator.boostOneLevel("T1")).isEqualTo("T2");
        assertThat(TierCalculator.boostOneLevel("T2")).isEqualTo("T3");
        assertThat(TierCalculator.boostOneLevel("T3")).isEqualTo("T3");
        assertThat(TierCalculator.tierForNewOrder("T3", "T3",
                Instant.parse("2026-07-01T00:00:00Z"), NOW)).isEqualTo("T3");
    }

    @Test
    @DisplayName("已成交订单不回溯：历史时点解析仍返回当时档位，与当前新订单档位独立")
    void historicalOrderTierNotAffectedByLaterChange() {
        // 6 月时教师为 T1；7/1 起升到 T2
        TierCalculator.TierChange change =
                TierCalculator.monthlyChange("T1", 20, NOW).orElseThrow();
        Instant laterNow = Instant.parse("2026-07-10T00:00:00Z");

        // 历史订单（6 月成交快照）保持 T1
        String snapshotAtDeal = TierCalculator.effectiveBaseTier("T1", change,
                Instant.parse("2026-06-15T08:30:00Z"));
        assertThat(snapshotAtDeal).isEqualTo("T1");

        // 7 月新订单使用新档 T2
        assertThat(TierCalculator.effectiveBaseTier("T1", change, laterNow)).isEqualTo("T2");
    }
}
