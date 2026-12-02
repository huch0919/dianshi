package com.dianshi.booking.domain;

import java.time.Instant;

import com.dianshi.booking.statemachine.TrialStates;

/**
 * 试课（表 trial_lesson，data-model §5 + M3 补充的爽约三列）。
 * <p>
 * price 为预约时的明码低价快照（教师单价 × 试课折扣）；discount_used=1 表示该师生对已
 * 消耗试课优惠（uk_student_teacher_discount 保证同一师生仅一行 discount_used=1）。
 * noShowParty/noShowAt/refundRatioBps 为 M3 补充的爽约列（正课爽约走 data-model §7 lesson）。
 */
public record TrialLesson(
        Long id,
        String trialNo,
        long studentId,
        long teacherId,
        String matchNo,
        Instant scheduledStart,
        Instant scheduledEnd,
        String mode,
        long price,
        TrialStates status,
        boolean discountUsed,
        String noShowParty,
        Instant noShowAt,
        Integer refundRatioBps,
        Instant createdAt) {
}
