package com.dianshi.matching.result;

import java.util.EnumSet;
import java.util.Map;

import com.dianshi.common.statemachine.TransitionGuard;

/**
 * 匹配结果行状态机（data-model §4）：SHOWN 展示后可追问/接受/过期；
 * INQUIRED 追问后可接受/过期；ACCEPTED 仅可过期；EXPIRED 为终态、无出边。
 * 迁移白名单外的推进一律抛 {@link com.dianshi.common.error.IllegalStateTransitionException}。
 */
public enum MatchResultState {

    SHOWN, INQUIRED, ACCEPTED, EXPIRED;

    public static final TransitionGuard<MatchResultState> GUARD = TransitionGuard.of(
            MatchResultState.class,
            Map.of(
                    SHOWN, EnumSet.of(INQUIRED, ACCEPTED, EXPIRED),
                    INQUIRED, EnumSet.of(ACCEPTED, EXPIRED),
                    ACCEPTED, EnumSet.of(EXPIRED),
                    EXPIRED, EnumSet.noneOf(MatchResultState.class)));

    /** 白名单放行校验：非法迁移抛 IllegalStateTransitionException。 */
    public static void assertTransition(MatchResultState from, MatchResultState to) {
        GUARD.assertTransition(from, to);
    }

    public static boolean canTransition(MatchResultState from, MatchResultState to) {
        return GUARD.canTransition(from, to);
    }
}
