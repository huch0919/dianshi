package com.dianshi.reputation.credit;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * 积分兑换记录（表 {@code credit_redemption}，data-model §10）。
 * <p>
 * <b>只产权益、不产资金</b>（宪法 VI）：本记录无任何金额字段，{@code itemType} 固定三值白名单，
 * 兑换只写权益参数，不触达 {@code settlement_ledger}。
 *
 * @param id              主键
 * @param redemptionNo    兑换单号（唯一）
 * @param teacherId       教师 id
 * @param itemType        权益类型（EXPOSURE_QUOTA/PRIORITY_BOOST/FEE_TIER）
 * @param costPoints      消耗积分（&gt;0，非金额）
 * @param snapshotId      兑换依据的积分快照 id（可复算余额，可为 null）
 * @param benefitValue    权益参数（配额数 / 优先级等级 / 档位码）
 * @param status          状态 APPLIED/EXPIRED/REVOKED
 * @param effectiveFrom   生效时间
 * @param expiresAt       到期时间（FEE_TIER 为 null，按自然月滚动）
 * @param remainingPoints 兑换后剩余可用积分（仅响应字段，不落库）
 */
public record CreditRedemption(
        Long id,
        String redemptionNo,
        long teacherId,
        ItemType itemType,
        int costPoints,
        Long snapshotId,
        String benefitValue,
        Status status,
        Instant effectiveFrom,
        Instant expiresAt,
        Integer remainingPoints) {

    /** 额外曝光配额（EXPOSURE_QUOTA 权益参数）。 */
    public static final int EXTRA_EXPOSURE = 20;
    /** 提升后的派单优先级等级（PRIORITY_BOOST 权益参数，1 最高）。 */
    public static final int BOOST_PRIORITY_LEVEL = 1;

    /** 权益类型白名单（严格三值，其它任何取值一律拒绝）。 */
    public enum ItemType {
        EXPOSURE_QUOTA(100, Duration.ofDays(30), "额外曝光配额"),
        PRIORITY_BOOST(200, Duration.ofDays(30), "派单优先级提升"),
        FEE_TIER(300, null, "费率档位提升一档");

        private final int costPoints;
        private final Duration activeDuration;
        private final String description;

        ItemType(int costPoints, Duration activeDuration, String description) {
            this.costPoints = costPoints;
            this.activeDuration = activeDuration;
            this.description = description;
        }

        public int costPoints() {
            return costPoints;
        }

        public String description() {
            return description;
        }

        /** 到期时间：FEE_TIER 无到期（按自然月滚动），其余为即时生效 + 有效期。 */
        public Instant expiresAt(Instant now) {
            return activeDuration == null ? null : now.plus(activeDuration);
        }

        /** 权益参数（无金额含义）：配额数 / 优先级等级 / 提升后的档位码。 */
        public String benefitValue(CreditSnapshot snapshot) {
            return switch (this) {
                case EXPOSURE_QUOTA -> String.valueOf(EXTRA_EXPOSURE);
                case PRIORITY_BOOST -> String.valueOf(BOOST_PRIORITY_LEVEL);
                case FEE_TIER -> TierCalculator.boostOneLevel(
                        snapshot == null || snapshot.feeTier() == null ? TierCalculator.TIER_T1
                                : snapshot.feeTier());
            };
        }

        /** 白名单解析：不在三值内返回 empty（调用方转 422 CREDIT_ITEM_NOT_ALLOWED）。 */
        public static Optional<ItemType> parse(String raw) {
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            for (ItemType type : values()) {
                if (type.name().equals(raw)) {
                    return Optional.of(type);
                }
            }
            return Optional.empty();
        }
    }

    /** 兑换状态（data-model §10）。 */
    public enum Status {
        APPLIED, EXPIRED, REVOKED
    }

    /** 生效标记：仅 APPLIED 计入「同一权益同时只允许一条生效记录」。 */
    public boolean active() {
        return status == Status.APPLIED;
    }

    /** 返回附带剩余积分的响应视图（remainingPoints 为契约响应字段，不落库）。 */
    public CreditRedemption withRemainingPoints(Integer remaining) {
        return new CreditRedemption(id, redemptionNo, teacherId, itemType, costPoints, snapshotId,
                benefitValue, status, effectiveFrom, expiresAt, remaining);
    }
}
