package com.dianshi.catalog.verify;

import java.util.EnumSet;
import java.util.Map;

import com.dianshi.common.statemachine.TransitionGuard;
import com.dianshi.catalog.domain.Teacher;

/**
 * 教师资质审核状态机（复用 platform-common 的 {@link TransitionGuard} 白名单机制）。
 * <p>
 * 合法迁移：PENDING → APPROVED/REJECTED；APPROVED → EXPIRED（资质到期，终态方向不可逆）；
 * REJECTED → PENDING（重新提交资质）；EXPIRED → PENDING（重新提交资质）。
 * 白名单之外的迁移抛 {@code IllegalStateTransitionException}（40904）。
 */
public final class VerifyStateMachine {

    private static final TransitionGuard<Teacher.VerifyStatus> GUARD = TransitionGuard.of(
            Teacher.VerifyStatus.class,
            Map.of(
                    Teacher.VerifyStatus.PENDING, EnumSet.of(Teacher.VerifyStatus.APPROVED, Teacher.VerifyStatus.REJECTED),
                    Teacher.VerifyStatus.APPROVED, EnumSet.of(Teacher.VerifyStatus.EXPIRED),
                    Teacher.VerifyStatus.REJECTED, EnumSet.of(Teacher.VerifyStatus.PENDING),
                    Teacher.VerifyStatus.EXPIRED, EnumSet.of(Teacher.VerifyStatus.PENDING)));

    private VerifyStateMachine() {
    }

    /** 白名单之外的迁移抛 {@code IllegalStateTransitionException}。 */
    public static void assertTransition(Teacher.VerifyStatus from, Teacher.VerifyStatus to) {
        GUARD.assertTransition(from, to);
    }

    public static TransitionGuard<Teacher.VerifyStatus> guard() {
        return GUARD;
    }
}
