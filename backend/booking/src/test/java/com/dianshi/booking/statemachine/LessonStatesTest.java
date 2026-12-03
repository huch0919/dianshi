package com.dianshi.booking.statemachine;

import com.dianshi.common.error.IllegalStateTransitionException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T053：课次状态机验收——非法迁移拒绝（SCHEDULED→SETTLED、CANCELED→SETTLED 必抛）、
 * SETTLED/CANCELED/PENDING_ARBITRATION 终态无出边、迁移表覆盖契约全部八态。
 */
class LessonStatesTest {

    @Test
    void transitionTableCoversAllContractStates() {
        // 契约 Lesson.status 八态全部出现在迁移表（含终态空出边）
        assertThat(LessonStates.guard().targetsOf(LessonStates.SCHEDULED))
                .containsExactlyInAnyOrder(LessonStates.STARTED, LessonStates.FINISHED, LessonStates.CANCELED);
        assertThat(LessonStates.guard().targetsOf(LessonStates.STARTED))
                .containsExactlyInAnyOrder(LessonStates.FINISHED, LessonStates.CANCELED);
        assertThat(LessonStates.guard().targetsOf(LessonStates.FINISHED))
                .containsExactly(LessonStates.PENDING_CONFIRM);
        assertThat(LessonStates.guard().targetsOf(LessonStates.PENDING_CONFIRM))
                .containsExactlyInAnyOrder(LessonStates.CONFIRMED, LessonStates.PENDING_ARBITRATION);
        assertThat(LessonStates.guard().targetsOf(LessonStates.CONFIRMED))
                .containsExactly(LessonStates.SETTLED);
        assertThat(LessonStates.guard().targetsOf(LessonStates.PENDING_ARBITRATION)).isEmpty();
        assertThat(LessonStates.guard().targetsOf(LessonStates.SETTLED)).isEmpty();
        assertThat(LessonStates.guard().targetsOf(LessonStates.CANCELED)).isEmpty();
    }

    @Test
    void declaredEdgesAreAllowed() {
        // 正向主链路：SCHEDULED→STARTED→FINISHED→PENDING_CONFIRM→CONFIRMED→SETTLED
        assertThatCode(() -> {
            LessonStates.assertTransition(LessonStates.SCHEDULED, LessonStates.STARTED);
            LessonStates.assertTransition(LessonStates.STARTED, LessonStates.FINISHED);
            LessonStates.assertTransition(LessonStates.FINISHED, LessonStates.PENDING_CONFIRM);
            LessonStates.assertTransition(LessonStates.PENDING_CONFIRM, LessonStates.CONFIRMED);
            LessonStates.assertTransition(LessonStates.CONFIRMED, LessonStates.SETTLED);
        }).doesNotThrowAnyException();
        // 旁路边：跳过打卡直接完课、爽约/提前取消、超时未确认转仲裁
        assertThatCode(() -> {
            LessonStates.assertTransition(LessonStates.SCHEDULED, LessonStates.FINISHED);
            LessonStates.assertTransition(LessonStates.SCHEDULED, LessonStates.CANCELED);
            LessonStates.assertTransition(LessonStates.STARTED, LessonStates.CANCELED);
            LessonStates.assertTransition(LessonStates.PENDING_CONFIRM, LessonStates.PENDING_ARBITRATION);
        }).doesNotThrowAnyException();
    }

    @Test
    void scheduledToSettledIsRejected() {
        assertThatThrownBy(() -> LessonStates.assertTransition(LessonStates.SCHEDULED, LessonStates.SETTLED))
                .as("未确认的课次不可直达 SETTLED，结算只能跟在 CONFIRMED 之后")
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> LessonStates.assertTransition(LessonStates.PENDING_CONFIRM, LessonStates.SETTLED))
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void canceledToSettledIsRejected() {
        assertThatThrownBy(() -> LessonStates.assertTransition(LessonStates.CANCELED, LessonStates.SETTLED))
                .as("验收点：CANCELED 为终态，CANCELED 后不可转 SETTLED")
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> LessonStates.assertTransition(LessonStates.CANCELED, LessonStates.CONFIRMED))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> LessonStates.assertTransition(LessonStates.CANCELED, LessonStates.SCHEDULED))
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void terminalStatesHaveNoOutgoingEdges() {
        assertThat(LessonStates.guard().targetsOf(LessonStates.SETTLED)).isEmpty();
        assertThat(LessonStates.guard().targetsOf(LessonStates.CANCELED)).isEmpty();
        assertThat(LessonStates.guard().targetsOf(LessonStates.PENDING_ARBITRATION))
                .as("T053 当前白名单：PENDING_ARBITRATION 为终态，裁定结算/退款属 M7 仲裁")
                .isEmpty();
        assertThatThrownBy(() -> LessonStates.assertTransition(LessonStates.SETTLED, LessonStates.SCHEDULED))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> LessonStates.assertTransition(LessonStates.SETTLED, LessonStates.SETTLED))
                .as("终态连自迁移也不允许")
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> LessonStates.assertTransition(
                LessonStates.PENDING_ARBITRATION, LessonStates.PENDING_ARBITRATION))
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void undeclaredEdgesAreRejected() {
        assertThatThrownBy(() -> LessonStates.assertTransition(LessonStates.FINISHED, LessonStates.CONFIRMED))
                .as("FINISHED 不可跳过待确认直达 CONFIRMED")
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> LessonStates.assertTransition(LessonStates.CONFIRMED, LessonStates.CANCELED))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> LessonStates.assertTransition(LessonStates.SCHEDULED, LessonStates.PENDING_CONFIRM))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> LessonStates.assertTransition(LessonStates.STARTED, LessonStates.CONFIRMED))
                .isInstanceOf(IllegalStateTransitionException.class);
    }
}
