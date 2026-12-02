package com.dianshi.matching.result;

import com.dianshi.common.error.IllegalStateTransitionException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T027 状态机验收：SHOWN→{INQUIRED,ACCEPTED,EXPIRED}、INQUIRED→{ACCEPTED,EXPIRED}、
 * ACCEPTED→{EXPIRED} 白名单放行；SHOWN→SHOWN、EXPIRED→SHOWN 等非法迁移抛
 * IllegalStateTransitionException；EXPIRED 为终态无出边。
 */
class MatchResultStateTest {

    @Test
    void whitelistTransitionsAreAllowed() {
        assertThat(MatchResultState.canTransition(MatchResultState.SHOWN, MatchResultState.INQUIRED)).isTrue();
        assertThat(MatchResultState.canTransition(MatchResultState.SHOWN, MatchResultState.ACCEPTED)).isTrue();
        assertThat(MatchResultState.canTransition(MatchResultState.SHOWN, MatchResultState.EXPIRED)).isTrue();
        assertThat(MatchResultState.canTransition(MatchResultState.INQUIRED, MatchResultState.ACCEPTED)).isTrue();
        assertThat(MatchResultState.canTransition(MatchResultState.INQUIRED, MatchResultState.EXPIRED)).isTrue();
        assertThat(MatchResultState.canTransition(MatchResultState.ACCEPTED, MatchResultState.EXPIRED)).isTrue();

        assertThatCode(() -> MatchResultState.assertTransition(MatchResultState.SHOWN, MatchResultState.EXPIRED))
                .doesNotThrowAnyException();
    }

    @Test
    void illegalTransitionsThrowIllegalStateTransition() {
        // 终态回退 / 自环 / 回退到展示态一律拒绝
        assertThatThrownBy(() -> MatchResultState.assertTransition(MatchResultState.EXPIRED, MatchResultState.SHOWN))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> MatchResultState.assertTransition(MatchResultState.SHOWN, MatchResultState.SHOWN))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> MatchResultState.assertTransition(MatchResultState.ACCEPTED, MatchResultState.SHOWN))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> MatchResultState.assertTransition(MatchResultState.ACCEPTED, MatchResultState.INQUIRED))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> MatchResultState.assertTransition(MatchResultState.INQUIRED, MatchResultState.SHOWN))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> MatchResultState.assertTransition(MatchResultState.EXPIRED, MatchResultState.ACCEPTED))
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void expiredIsTerminalWithoutOutgoingEdges() {
        assertThat(MatchResultState.GUARD.targetsOf(MatchResultState.EXPIRED))
                .as("EXPIRED 无出边").isEmpty();
        for (MatchResultState target : MatchResultState.values()) {
            assertThat(MatchResultState.canTransition(MatchResultState.EXPIRED, target))
                    .as("EXPIRED → %s 必须拒绝", target).isFalse();
        }
    }
}
