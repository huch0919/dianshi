package com.dianshi.booking.statemachine;

import java.util.EnumSet;
import java.util.Map;

import com.dianshi.common.statemachine.TransitionGuard;

/**
 * 试课状态机（T041，契约 parent-api Trial.status 七态全部入表，data-model §5）。
 * <p>
 * 允许的有向边（白名单之外的迁移抛 {@code IllegalStateTransitionException}，40904）：
 * <pre>
 * BOOKED → {STARTED, CANCELED, NO_SHOW_TEACHER, NO_SHOW_GUARDIAN}
 * STARTED → {COMPLETED, NO_SHOW_TEACHER, NO_SHOW_GUARDIAN}
 * COMPLETED → {REFUNDED}（首课不满意全额退）
 * CANCELED → {REFUNDED}
 * NO_SHOW_TEACHER → {REFUNDED}
 * NO_SHOW_GUARDIAN → {REFUNDED}
 * REFUNDED → {}（终态）
 * </pre>
 */
public enum TrialStates {

    BOOKED, STARTED, COMPLETED, CANCELED, NO_SHOW_TEACHER, NO_SHOW_GUARDIAN, REFUNDED;

    private static final TransitionGuard<TrialStates> GUARD = TransitionGuard.of(TrialStates.class, Map.of(
            BOOKED, EnumSet.of(STARTED, CANCELED, NO_SHOW_TEACHER, NO_SHOW_GUARDIAN),
            STARTED, EnumSet.of(COMPLETED, NO_SHOW_TEACHER, NO_SHOW_GUARDIAN),
            COMPLETED, EnumSet.of(REFUNDED),
            CANCELED, EnumSet.of(REFUNDED),
            NO_SHOW_TEACHER, EnumSet.of(REFUNDED),
            NO_SHOW_GUARDIAN, EnumSet.of(REFUNDED),
            REFUNDED, EnumSet.noneOf(TrialStates.class)));

    /** 迁移白名单守卫（供测试与仓储守卫复用）。 */
    public static TransitionGuard<TrialStates> guard() {
        return GUARD;
    }

    /** 白名单之外的迁移抛 {@code IllegalStateTransitionException}。 */
    public static void assertTransition(TrialStates from, TrialStates to) {
        GUARD.assertTransition(from, to);
    }
}
