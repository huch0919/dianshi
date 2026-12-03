package com.dianshi.reputation.statemachine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.common.error.IllegalStateTransitionException;

/**
 * 评价状态机测试（T065，验收：HIDDEN 评价不计入积分；档位变更只写下一自然月生效记录）。
 */
class ReviewStatesTest {

    @Test
    @DisplayName("PUBLISHED → HIDDEN / BLOCKED 合法")
    void publishedTransitions() {
        ReviewStates.assertTransition(ReviewStates.PUBLISHED, ReviewStates.HIDDEN);
        ReviewStates.assertTransition(ReviewStates.PUBLISHED, ReviewStates.BLOCKED);
    }

    @Test
    @DisplayName("HIDDEN → PUBLISHED / BLOCKED 合法（申诉恢复或升级封锁）")
    void hiddenTransitions() {
        ReviewStates.assertTransition(ReviewStates.HIDDEN, ReviewStates.PUBLISHED);
        ReviewStates.assertTransition(ReviewStates.HIDDEN, ReviewStates.BLOCKED);
    }

    @Test
    @DisplayName("BLOCKED 为终态，任何出边非法")
    void blockedIsTerminal() {
        assertThatThrownBy(() -> ReviewStates.assertTransition(ReviewStates.BLOCKED, ReviewStates.PUBLISHED))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> ReviewStates.assertTransition(ReviewStates.BLOCKED, ReviewStates.HIDDEN))
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    @DisplayName("HIDDEN 评价不计入积分（countsTowardCredit = false）")
    void hiddenDoesNotCountTowardCredit() {
        assertThat(ReviewStates.PUBLISHED.countsTowardCredit()).isTrue();
        assertThat(ReviewStates.HIDDEN.countsTowardCredit()).isFalse();
        assertThat(ReviewStates.BLOCKED.countsTowardCredit()).isFalse();
    }

    @Test
    @DisplayName("守卫白名单 targetsOf 与 canTransition 一致")
    void guardTargetsConsistent() {
        assertThat(ReviewStates.guard().targetsOf(ReviewStates.PUBLISHED))
                .containsExactlyInAnyOrder(ReviewStates.HIDDEN, ReviewStates.BLOCKED);
        assertThat(ReviewStates.guard().targetsOf(ReviewStates.HIDDEN))
                .containsExactlyInAnyOrder(ReviewStates.PUBLISHED, ReviewStates.BLOCKED);
        assertThat(ReviewStates.guard().targetsOf(ReviewStates.BLOCKED)).isEmpty();
        assertThat(ReviewStates.guard().canTransition(ReviewStates.PUBLISHED, ReviewStates.HIDDEN)).isTrue();
        assertThat(ReviewStates.guard().canTransition(ReviewStates.BLOCKED, ReviewStates.PUBLISHED)).isFalse();
    }
}
