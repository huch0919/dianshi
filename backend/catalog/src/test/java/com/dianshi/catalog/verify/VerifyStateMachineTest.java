package com.dianshi.catalog.verify;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.common.error.IllegalStateTransitionException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T014：教师资质审核状态机白名单验收。
 */
class VerifyStateMachineTest {

    @Test
    void allowedTransitionsPassThrough() {
        assertThatCode(() -> {
            VerifyStateMachine.assertTransition(Teacher.VerifyStatus.PENDING, Teacher.VerifyStatus.APPROVED);
            VerifyStateMachine.assertTransition(Teacher.VerifyStatus.PENDING, Teacher.VerifyStatus.REJECTED);
            VerifyStateMachine.assertTransition(Teacher.VerifyStatus.REJECTED, Teacher.VerifyStatus.PENDING);
            VerifyStateMachine.assertTransition(Teacher.VerifyStatus.EXPIRED, Teacher.VerifyStatus.PENDING);
            VerifyStateMachine.assertTransition(Teacher.VerifyStatus.APPROVED, Teacher.VerifyStatus.EXPIRED);
        }).doesNotThrowAnyException();
    }

    @Test
    void illegalTransitionsAreRejectedWithIllegalStateTransitionException() {
        // PENDING 只能去 APPROVED/REJECTED，不能直接到 EXPIRED
        assertThatThrownBy(() -> VerifyStateMachine.assertTransition(
                Teacher.VerifyStatus.PENDING, Teacher.VerifyStatus.EXPIRED))
                .isInstanceOf(IllegalStateTransitionException.class);
        // 过期后必须重新提交审核，不能直接恢复生效
        assertThatThrownBy(() -> VerifyStateMachine.assertTransition(
                Teacher.VerifyStatus.EXPIRED, Teacher.VerifyStatus.APPROVED))
                .isInstanceOf(IllegalStateTransitionException.class);
        // 驳回后必须先重新提交（→PENDING），不能直接改判通过
        assertThatThrownBy(() -> VerifyStateMachine.assertTransition(
                Teacher.VerifyStatus.REJECTED, Teacher.VerifyStatus.APPROVED))
                .isInstanceOf(IllegalStateTransitionException.class);
        // 自环迁移同样非法
        assertThatThrownBy(() -> VerifyStateMachine.assertTransition(
                Teacher.VerifyStatus.PENDING, Teacher.VerifyStatus.PENDING))
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void approvedOnlyTransitionsToExpiredAndNeverBackwards() {
        assertThatCode(() -> VerifyStateMachine.assertTransition(
                Teacher.VerifyStatus.APPROVED, Teacher.VerifyStatus.EXPIRED))
                .doesNotThrowAnyException();

        // APPROVED 是终态方向：不可回到 PENDING/REJECTED，也不可自环
        for (Teacher.VerifyStatus target : Teacher.VerifyStatus.values()) {
            if (target == Teacher.VerifyStatus.EXPIRED) {
                continue;
            }
            assertThatThrownBy(() -> VerifyStateMachine.assertTransition(Teacher.VerifyStatus.APPROVED, target))
                    .as("APPROVED -> %s 必须非法（终态方向不可逆）", target)
                    .isInstanceOf(IllegalStateTransitionException.class);
        }
    }

    @Test
    void guardExposesOnlyDeclaredTargets() {
        assertThat(VerifyStateMachine.guard().targetsOf(Teacher.VerifyStatus.PENDING))
                .containsExactlyInAnyOrder(Teacher.VerifyStatus.APPROVED, Teacher.VerifyStatus.REJECTED);
        assertThat(VerifyStateMachine.guard().targetsOf(Teacher.VerifyStatus.APPROVED))
                .containsExactly(Teacher.VerifyStatus.EXPIRED);
        assertThat(VerifyStateMachine.guard().targetsOf(Teacher.VerifyStatus.REJECTED))
                .containsExactly(Teacher.VerifyStatus.PENDING);
        assertThat(VerifyStateMachine.guard().targetsOf(Teacher.VerifyStatus.EXPIRED))
                .containsExactly(Teacher.VerifyStatus.PENDING);
    }
}
