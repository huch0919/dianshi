package com.dianshi.reputation.statemachine;

import java.util.EnumSet;
import java.util.Map;

import com.dianshi.common.statemachine.TransitionGuard;

/**
 * 评价状态机（T065，契约 review.status 三态：PUBLISHED/HIDDEN/BLOCKED，data-model §9）。
 * <p>
 * 允许的有向边（白名单之外的迁移抛 {@code IllegalStateTransitionException}，40904）：
 * <pre>
 * PUBLISHED → {HIDDEN, BLOCKED}   管理侧隐藏/风控封锁
 * HIDDEN    → {PUBLISHED, BLOCKED} 申诉恢复或升级封锁
 * BLOCKED   → {}（终态：封锁后不可恢复，只可由人工新建评价）
 * </pre>
 * <p>
 * 积分语义（FR-026/FR-027，宪法 VI）：
 * <ul>
 *   <li>仅 {@code PUBLISHED} 评价计入积分；{@code HIDDEN} 评价不计入积分，
 *       由 {@link ReviewStates#countsTowardCredit()} 判定；</li>
 *   <li>积分只影响曝光配额、派单优先级与费率档位，档位变更只写下一自然月生效记录
 *       （{@code credit_snapshot.snapshot_at} 取次月 1 日 00:00:00Z，回溯不生效）。</li>
 * </ul>
 */
public enum ReviewStates {

    PUBLISHED, HIDDEN, BLOCKED;

    private static final TransitionGuard<ReviewStates> GUARD = TransitionGuard.of(ReviewStates.class, Map.of(
            PUBLISHED, EnumSet.of(HIDDEN, BLOCKED),
            HIDDEN, EnumSet.of(PUBLISHED, BLOCKED),
            BLOCKED, EnumSet.noneOf(ReviewStates.class)));

    /** 迁移白名单守卫（供测试与仓储守卫复用）。 */
    public static TransitionGuard<ReviewStates> guard() {
        return GUARD;
    }

    /** 白名单之外的迁移抛 {@code IllegalStateTransitionException}。 */
    public static void assertTransition(ReviewStates from, ReviewStates to) {
        GUARD.assertTransition(from, to);
    }

    /** 该状态的评价是否计入教师信用积分（仅 PUBLISHED 计入；HIDDEN 不计入积分）。 */
    public boolean countsTowardCredit() {
        return this == PUBLISHED;
    }
}
