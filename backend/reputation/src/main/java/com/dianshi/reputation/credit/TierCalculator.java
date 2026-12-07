package com.dianshi.reputation.credit;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * 权益换算（T071，FR-026/FR-027）：曝光配额、派单优先级、费率档位。
 * <ul>
 *   <li><b>基准档位</b>按自然月已消课有效课时计算：T1 &lt; 20 ≤ T2 &lt; 50 ≤ T3（SC-004 月均 20 节为 T2 起点）；</li>
 *   <li><b>次月生效</b>：本月统计只生成下一自然月 1 日 00:00:00Z 生效的档位变更，不回溯；</li>
 *   <li><b>兑换档位</b>：FEE_TIER 权益在生效期内让<b>新订单</b>提升一档（最高 T3），到期回落基准档；
 *       已成交订单沿用成交时快照档位，计算器不触碰历史订单。</li>
 * </ul>
 * 纯函数实现，不读写数据库；持久化与事件由 {@link CreditRedemptionService} 负责。
 */
public final class TierCalculator {

    public static final String TIER_T1 = "T1";
    public static final String TIER_T2 = "T2";
    public static final String TIER_T3 = "T3";

    /** T2 起点：自然月有效课时 ≥ 20（SC-004 教师月均有效课时）。 */
    public static final int T2_MIN_LESSONS = 20;
    /** T3 起点：自然月有效课时 ≥ 50。 */
    public static final int T3_MIN_LESSONS = 50;

    private TierCalculator() {
    }

    /** 按自然月有效课时计算基准档位。 */
    public static String baseTierOf(int effectiveLessons) {
        if (effectiveLessons >= T3_MIN_LESSONS) {
            return TIER_T3;
        }
        if (effectiveLessons >= T2_MIN_LESSONS) {
            return TIER_T2;
        }
        return TIER_T1;
    }

    /** 档位变更生效时点：下一自然月 1 日 00:00:00Z（本月统计不回溯）。 */
    public static Instant nextTierEffectiveAt(Instant now) {
        return Instant.from(now.atZone(ZoneOffset.UTC)
                .plusMonths(1)
                .withDayOfMonth(1)
                .truncatedTo(ChronoUnit.DAYS));
    }

    /**
     * 生成月度档位变更记录；档位未变化返回 empty（不写无意义的下一月记录）。
     */
    public static Optional<TierChange> monthlyChange(String currentTier, int lastMonthEffectiveLessons, Instant now) {
        String nextTier = baseTierOf(lastMonthEffectiveLessons);
        if (nextTier.equals(currentTier)) {
            return Optional.empty();
        }
        return Optional.of(new TierChange(currentTier, nextTier, nextTierEffectiveAt(now)));
    }

    /**
     * 解析 {@code now} 时点实际生效的基准档位。
     * <p>
     * 变更仅在 {@code pendingChange.effectiveAt()} 起生效：生效前沿用 {@code currentTier}
     * （含降档场景，不能简单按「前一档」推算），生效后切换到 {@code pendingChange.toTier()}。
     *
     * @param currentTier  当前已生效档位
     * @param pendingChange 月度待生效变更（可为 null）
     * @param now          目标时点
     */
    public static String effectiveBaseTier(String currentTier, TierChange pendingChange, Instant now) {
        if (pendingChange != null && !now.isBefore(pendingChange.effectiveAt())) {
            return pendingChange.toTier();
        }
        return currentTier;
    }

    /**
     * 新订单适用档位：基准档位 + FEE_TIER 权益。
     * <p>
     * 权益在 {@code [生效期, benefitExpiresAt)} 内提升档位（取基准档与权益档的较高者），
     * 到期回落基准档，不回溯。调用方只在「新订单成交时」调用本方法；已成交订单直接使用订单快照
     * {@code fee_tier}，本方法不改变历史订单。
     *
     * @param baseTier         当前生效基准档位
     * @param benefitTier      兑换所得档位（null/空表示无 FEE_TIER 权益）
     * @param benefitExpiresAt 权益到期时点（null 视为不过期）
     * @param now              下单时点
     */
    public static String tierForNewOrder(String baseTier, String benefitTier,
                                         Instant benefitExpiresAt, Instant now) {
        if (benefitTier == null || benefitTier.isBlank()) {
            return baseTier;
        }
        if (benefitExpiresAt != null && !now.isBefore(benefitExpiresAt)) {
            return baseTier; // 权益到期回落，不回溯
        }
        return higherTier(baseTier, benefitTier);
    }

    /** 兑换所得档位只提升一档（T1→T2、T2→T3，T3 封顶）。 */
    public static String boostOneLevel(String tier) {
        return switch (tier) {
            case TIER_T1 -> TIER_T2;
            case TIER_T2 -> TIER_T3;
            default -> TIER_T3;
        };
    }

    private static String higherTier(String a, String b) {
        return rankOf(a) >= rankOf(b) ? a : b;
    }

    private static int rankOf(String tier) {
        return switch (tier) {
            case TIER_T3 -> 3;
            case TIER_T2 -> 2;
            default -> 1;
        };
    }

    /** 档位变更记录（从 from 到 to，生效于 effectiveAt）。 */
    public record TierChange(String fromTier, String toTier, Instant effectiveAt) {
    }
}
