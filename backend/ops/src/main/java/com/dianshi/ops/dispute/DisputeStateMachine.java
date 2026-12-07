package com.dianshi.ops.dispute;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Map;

import com.dianshi.common.statemachine.TransitionGuard;

/**
 * 争议状态机（T085，US9 场景 3）：OPEN → EVIDENCE → DECIDING → DECIDED → CLOSED。
 * <pre>
 * OPEN      → {EVIDENCE, DECIDED}   发起举证或直接裁决
 * EVIDENCE  → {DECIDING, DECIDED}   举证完成进入裁决
 * DECIDING  → {DECIDED}             裁决完成
 * DECIDED   → {CLOSED}              归档
 * CLOSED    → {}                    终态
 * </pre>
 * 另提供「7 个工作日」裁决截止计算（跳周末）。
 */
public enum DisputeStateMachine {

    OPEN, EVIDENCE, DECIDING, DECIDED, CLOSED;

    /** 裁决时限：7 个工作日。 */
    public static final int DECIDE_BUSINESS_DAYS = 7;

    private static final TransitionGuard<DisputeStateMachine> GUARD = TransitionGuard.of(
            DisputeStateMachine.class,
            Map.of(
                    OPEN, EnumSet.of(EVIDENCE, DECIDED),
                    EVIDENCE, EnumSet.of(DECIDING, DECIDED),
                    DECIDING, EnumSet.of(DECIDED),
                    DECIDED, EnumSet.of(CLOSED),
                    CLOSED, EnumSet.noneOf(DisputeStateMachine.class)));

    public static TransitionGuard<DisputeStateMachine> guard() {
        return GUARD;
    }

    public static void assertTransition(DisputeStateMachine from, DisputeStateMachine to) {
        GUARD.assertTransition(from, to);
    }

    public boolean isTerminal() {
        return this == CLOSED;
    }

    /** 逾期可自动裁决的状态（尚未进入 DECIDED/CLOSED）。 */
    public boolean awaitingDecision() {
        return this == OPEN || this == EVIDENCE || this == DECIDING;
    }

    /**
     * 裁决截止时间：从 {@code from} 起顺延 7 个工作日（跳过周六周日），时间部分保持不变。
     */
    public static Instant decideDeadline(Instant from) {
        LocalDate date = from.atZone(ZoneOffset.UTC).toLocalDate();
        int remaining = DECIDE_BUSINESS_DAYS;
        while (remaining > 0) {
            date = date.plusDays(1);
            DayOfWeek day = date.getDayOfWeek();
            if (day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY) {
                remaining--;
            }
        }
        return date.atStartOfDay().toInstant(ZoneOffset.UTC);
    }
}
