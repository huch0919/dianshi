package com.dianshi.booking.domain;

import java.time.Instant;

import com.dianshi.booking.statemachine.LessonStates;

/**
 * 课次（表 {@code lesson}，data-model §7）。
 * <p>
 * 状态归 booking 所有：SCHEDULED/STARTED/FINISHED/PENDING_CONFIRM 由履约侧推进，
 * CONFIRMED 由家长确认推进，SETTLED 仅由 SETTLE_COMPLETED 事件推进（SettlementEventListener），
 * PENDING_ARBITRATION 由超时扫描（ConfirmTimeoutJob）推进；CANCELED 为终态。
 * lesson 表无 finished_at 列，完课事实时间经 confirm_deadline（= finished_at + 48h）投影。
 */
public record Lesson(
        Long id,
        String lessonNo,
        String orderNo,
        int seqNo,
        long teacherId,
        long studentId,
        Long roomId,
        Instant scheduledStart,
        Instant scheduledEnd,
        String mode,
        Instant teacherCheckinAt,
        Instant confirmDeadline,
        Instant confirmedAt,
        LessonStates status,
        String noShowParty,
        Instant noShowAt,
        Integer refundRatioBps,
        Instant createdAt) {
}
