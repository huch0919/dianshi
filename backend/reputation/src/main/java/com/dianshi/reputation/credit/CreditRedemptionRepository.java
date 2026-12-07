package com.dianshi.reputation.credit;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 积分兑换记录仓储（T106，表 {@code credit_redemption}，data-model §10）。
 * <p>
 * 本仓储只读写权益记录，<b>不触达任何资金表</b>（宪法 VI）。
 */
public interface CreditRedemptionRepository {

    /** 落库（uk_active_item 冲突抛 DuplicateKeyException——同类权益并发重复兑换兜底）。 */
    CreditRedemption save(CreditRedemption redemption);

    /** 同一教师同一权益当前生效记录（status=APPLIED 且未到期）。 */
    Optional<CreditRedemption> findActive(long teacherId, CreditRedemption.ItemType itemType, Instant now);

    /**
     * 将已过期但仍标记 APPLIED 的记录置为 EXPIRED，返回更新行数。
     * <p>
     * 在兑换前调用，保证「生效期内」语义：过期的历史记录不再阻断新的兑换。
     */
    int expireStale(long teacherId, CreditRedemption.ItemType itemType, Instant now);

    /** 该教师累计已消耗积分（Σ cost_points，全部状态）。 */
    int sumCostPoints(long teacherId);

    /** 该教师兑换历史（按生效时间倒序）。 */
    List<CreditRedemption> findByTeacher(long teacherId);
}
