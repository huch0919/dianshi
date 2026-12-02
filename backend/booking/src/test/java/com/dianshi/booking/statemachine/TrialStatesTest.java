package com.dianshi.booking.statemachine;

import com.dianshi.common.error.IllegalStateTransitionException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T041：试课状态机验收——非法迁移拒绝、终态无出边、迁移表覆盖契约全部七态。
 */
class TrialStatesTest {

    @Test
    void bookedToRefundedIsRejected() {
        assertThatThrownBy(() -> TrialStates.assertTransition(TrialStates.BOOKED, TrialStates.REFUNDED))
                .as("未上课不可直接退款，必须先进入 CANCELED/NO_SHOW_* 等已结状态")
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void refundedIsTerminal() {
        assertThat(TrialStates.guard().targetsOf(TrialStates.REFUNDED)).isEmpty();
        assertThatThrownBy(() -> TrialStates.assertTransition(TrialStates.REFUNDED, TrialStates.BOOKED))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> TrialStates.assertTransition(TrialStates.REFUNDED, TrialStates.REFUNDED))
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void transitionTableCoversAllContractStates() {
        // 契约 Trial.status 七态全部出现在迁移表
        assertThat(TrialStates.guard().targetsOf(TrialStates.BOOKED))
                .containsExactlyInAnyOrder(TrialStates.STARTED, TrialStates.CANCELED,
                        TrialStates.NO_SHOW_TEACHER, TrialStates.NO_SHOW_GUARDIAN);
        assertThat(TrialStates.guard().targetsOf(TrialStates.STARTED))
                .containsExactlyInAnyOrder(TrialStates.COMPLETED, TrialStates.NO_SHOW_TEACHER,
                        TrialStates.NO_SHOW_GUARDIAN);
        assertThat(TrialStates.guard().targetsOf(TrialStates.COMPLETED))
                .containsExactly(TrialStates.REFUNDED);
        assertThat(TrialStates.guard().targetsOf(TrialStates.CANCELED))
                .containsExactly(TrialStates.REFUNDED);
        assertThat(TrialStates.guard().targetsOf(TrialStates.NO_SHOW_TEACHER))
                .containsExactly(TrialStates.REFUNDED);
        assertThat(TrialStates.guard().targetsOf(TrialStates.NO_SHOW_GUARDIAN))
                .containsExactly(TrialStates.REFUNDED);
        assertThat(TrialStates.guard().targetsOf(TrialStates.REFUNDED)).isEmpty();
    }

    @Test
    void declaredEdgesAreAllowed() {
        assertThatCode(() -> {
            TrialStates.assertTransition(TrialStates.BOOKED, TrialStates.STARTED);
            TrialStates.assertTransition(TrialStates.BOOKED, TrialStates.CANCELED);
            TrialStates.assertTransition(TrialStates.BOOKED, TrialStates.NO_SHOW_TEACHER);
            TrialStates.assertTransition(TrialStates.BOOKED, TrialStates.NO_SHOW_GUARDIAN);
            TrialStates.assertTransition(TrialStates.STARTED, TrialStates.COMPLETED);
            TrialStates.assertTransition(TrialStates.STARTED, TrialStates.NO_SHOW_GUARDIAN);
            TrialStates.assertTransition(TrialStates.COMPLETED, TrialStates.REFUNDED);
            TrialStates.assertTransition(TrialStates.CANCELED, TrialStates.REFUNDED);
            TrialStates.assertTransition(TrialStates.NO_SHOW_TEACHER, TrialStates.REFUNDED);
        }).doesNotThrowAnyException();
    }

    @Test
    void undeclaredEdgesAreRejected() {
        assertThatThrownBy(() -> TrialStates.assertTransition(TrialStates.COMPLETED, TrialStates.STARTED))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> TrialStates.assertTransition(TrialStates.CANCELED, TrialStates.BOOKED))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> TrialStates.assertTransition(TrialStates.STARTED, TrialStates.CANCELED))
                .as("已开课不再允许普通取消")
                .isInstanceOf(IllegalStateTransitionException.class);
    }
}
