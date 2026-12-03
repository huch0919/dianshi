package com.dianshi.booking.statemachine;

import java.util.EnumSet;
import java.util.Map;

import com.dianshi.common.statemachine.TransitionGuard;

/**
 * 课次状态机（T053，契约 parent-api Lesson.status 八态全部入表，data-model §7）。
 * <p>
 * 允许的有向边（白名单之外的迁移抛 {@code IllegalStateTransitionException}，40904）：
 * <pre>
 * SCHEDULED → {STARTED, FINISHED, CANCELED}
 * STARTED → {FINISHED, CANCELED}
 * FINISHED → {PENDING_CONFIRM}
 * PENDING_CONFIRM → {CONFIRMED, PENDING_ARBITRATION}
 * CONFIRMED → {SETTLED}
 * PENDING_ARBITRATION → {}（终态：裁定结算/退款由 M7 仲裁落定，当前白名单无出边）
 * SETTLED → {}（终态，仅由 SETTLE_COMPLETED 事件推进，禁止其他路径置位）
 * CANCELED → {}（终态；验收点：CANCELED 后不可转 SETTLED）
 * </pre>
 */
public enum LessonStates {

    SCHEDULED, STARTED, FINISHED, PENDING_CONFIRM, CONFIRMED, PENDING_ARBITRATION, SETTLED, CANCELED;

    private static final TransitionGuard<LessonStates> GUARD = TransitionGuard.of(LessonStates.class, Map.of(
            SCHEDULED, EnumSet.of(STARTED, FINISHED, CANCELED),
            STARTED, EnumSet.of(FINISHED, CANCELED),
            FINISHED, EnumSet.of(PENDING_CONFIRM),
            PENDING_CONFIRM, EnumSet.of(CONFIRMED, PENDING_ARBITRATION),
            CONFIRMED, EnumSet.of(SETTLED),
            PENDING_ARBITRATION, EnumSet.noneOf(LessonStates.class),
            SETTLED, EnumSet.noneOf(LessonStates.class),
            CANCELED, EnumSet.noneOf(LessonStates.class)));

    /** 迁移白名单守卫（供测试与仓储守卫复用）。 */
    public static TransitionGuard<LessonStates> guard() {
        return GUARD;
    }

    /** 白名单之外的迁移抛 {@code IllegalStateTransitionException}。 */
    public static void assertTransition(LessonStates from, LessonStates to) {
        GUARD.assertTransition(from, to);
    }
}
