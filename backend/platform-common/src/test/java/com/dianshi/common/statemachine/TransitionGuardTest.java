package com.dianshi.common.statemachine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;

import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.error.IllegalStateTransitionException;
import org.junit.jupiter.api.Test;

class TransitionGuardTest {

    enum Status { CREATED, PAID, CONFIRMED, CANCELLED }

    private TransitionGuard<Status> guard() {
        Map<Status, EnumSet<Status>> transitions = new EnumMap<>(Status.class);
        transitions.put(Status.CREATED, EnumSet.of(Status.PAID, Status.CANCELLED));
        transitions.put(Status.PAID, EnumSet.of(Status.CONFIRMED));
        transitions.put(Status.CONFIRMED, EnumSet.noneOf(Status.class));
        transitions.put(Status.CANCELLED, EnumSet.noneOf(Status.class));
        return TransitionGuard.of(Status.class, transitions);
    }

    @Test
    void allowsDeclaredTransition() {
        TransitionGuard<Status> guard = guard();

        assertThat(guard.canTransition(Status.CREATED, Status.PAID)).isTrue();
        guard.assertTransition(Status.PAID, Status.CONFIRMED);
        assertThat(guard.targetsOf(Status.CREATED)).containsExactlyInAnyOrder(Status.PAID, Status.CANCELLED);
    }

    @Test
    void rejectsUndeclaredTransition() {
        TransitionGuard<Status> guard = guard();

        assertThatThrownBy(() -> guard.assertTransition(Status.CREATED, Status.CONFIRMED))
                .isInstanceOf(IllegalStateTransitionException.class)
                .satisfies(ex -> assertThat(((IllegalStateTransitionException) ex).errorCode())
                        .isEqualTo(ErrorCode.ILLEGAL_STATE_TRANSITION))
                .hasMessageContaining("CREATED")
                .hasMessageContaining("CONFIRMED");
    }

    @Test
    void terminalStateIsIrreversible() {
        TransitionGuard<Status> guard = guard();

        assertThat(guard.canTransition(Status.CONFIRMED, Status.CANCELLED)).isFalse();
        assertThat(guard.canTransition(Status.CANCELLED, Status.CREATED)).isFalse();
        assertThatThrownBy(() -> guard.assertTransition(Status.CONFIRMED, Status.PAID))
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void nullStateIsRejected() {
        assertThat(guard().canTransition(null, Status.PAID)).isFalse();
        assertThat(guard().canTransition(Status.PAID, null)).isFalse();
    }
}
