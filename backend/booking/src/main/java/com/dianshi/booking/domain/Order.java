package com.dianshi.booking.domain;

import java.time.Instant;

import com.dianshi.booking.statemachine.OrderStates;

/**
 * 课时包订单（表 {@code order}，data-model §6；表名为 MySQL 保留字，SQL 一律反引号引用）。
 * <p>
 * unitPrice/platformFeeBps/feeTier 为下单时锁定的成交快照，教师改价或积分变化均不回溯；
 * status 由 booking 依据 settlement 事件推进（settlement 不写本表）。
 */
public record Order(
        Long id,
        String orderNo,
        long guardianAccountId,
        long studentId,
        long teacherId,
        int packageLessons,
        long unitPrice,
        long totalAmount,
        int platformFeeBps,
        String feeTier,
        OrderStates status,
        Instant paidAt,
        String escrowTxnNo,
        String closedReason,
        Instant createdAt) {
}
