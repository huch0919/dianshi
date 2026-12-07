package com.dianshi.safety.statemachine;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;

import com.dianshi.common.statemachine.TransitionGuard;

/**
 * 安全事件状态机（T074，FR-034）：TRIGGERED → NOTIFIED → HANDLING → CLOSED。
 * <p>
 * 允许的有向边（白名单之外的迁移抛 40904）：
 * <pre>
 * TRIGGERED → {NOTIFIED, CLOSED}   已通知家长/运营，或误触直接关闭
 * NOTIFIED  → {HANDLING, CLOSED}   运营接手处置或确认无风险关闭
 * HANDLING  → {CLOSED}             处置完成关闭
 * CLOSED    → {}                   终态：关闭后不可再迁移，也不可再触发通知
 * </pre>
 * 每次迁移经 {@link #migrateTo(SafetyEventStates, Instant)} 产出 {@link StateChange}，
 * 携带 {@code occurredAt} 时间戳，供事件表逐条留痕。
 */
public enum SafetyEventStates {

    TRIGGERED, NOTIFIED, HANDLING, CLOSED;

    private static final TransitionGuard<SafetyEventStates> GUARD = TransitionGuard.of(
            SafetyEventStates.class,
            Map.of(
                    TRIGGERED, EnumSet.of(NOTIFIED, CLOSED),
                    NOTIFIED, EnumSet.of(HANDLING, CLOSED),
                    HANDLING, EnumSet.of(CLOSED),
                    CLOSED, EnumSet.noneOf(SafetyEventStates.class)));

    /** 迁移白名单守卫（供测试与仓储守卫复用）。 */
    public static TransitionGuard<SafetyEventStates> guard() {
        return GUARD;
    }

    /** 白名单之外的迁移抛 {@code IllegalStateTransitionException}（40904）。 */
    public static void assertTransition(SafetyEventStates from, SafetyEventStates to) {
        GUARD.assertTransition(from, to);
    }

    /** 终态判定：CLOSED 后不可再触发通知或继续处置。 */
    public boolean isTerminal() {
        return this == CLOSED;
    }

    /** 是否仍可向家长/运营触发通知（CLOSED 禁止）。 */
    public boolean canNotify() {
        return this != CLOSED;
    }

    /**
     * 执行一次状态迁移并记录时间戳（验收：每次迁移留时间戳）。
     *
     * @param target 目标状态
     * @param at     迁移发生时间（UTC）
     * @return 带时间戳的迁移记录
     */
    public StateChange migrateTo(SafetyEventStates target, Instant at) {
        assertTransition(this, target);
        if (at == null) {
            throw new IllegalArgumentException("迁移时间戳不能为空");
        }
        return new StateChange(this, target, at);
    }

    /** 状态迁移留痕记录（表 safety_event 的 from/to/occurred_at 三元组）。 */
    public record StateChange(SafetyEventStates from, SafetyEventStates to, Instant occurredAt) {
    }
}
