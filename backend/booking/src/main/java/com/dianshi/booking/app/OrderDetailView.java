package com.dianshi.booking.app;

import java.util.List;

import com.dianshi.booking.domain.Order;

/**
 * 订单详情视图（契约 parent-api OrderDetail = Order 超集 + 课次消耗统计与明细）。
 * consumedLessons = count(CONFIRMED, SETTLED)；pendingArbitrationLessons = count(PENDING_ARBITRATION)；
 * remainingLessons = packageLessons − consumed − arbitrating（待仲裁课次暂不计入可消余量）。
 */
public record OrderDetailView(
        String orderNo,
        String status,
        int packageLessons,
        long unitPrice,
        long totalAmount,
        int platformFeeBps,
        String escrowTxnNo,
        String feeTier,
        int consumedLessons,
        int remainingLessons,
        int pendingArbitrationLessons,
        List<LessonView> lessons) {

    public static OrderDetailView of(Order order, int consumedLessons, int pendingArbitrationLessons,
                                     List<LessonView> lessons) {
        return new OrderDetailView(order.orderNo(), order.status().name(), order.packageLessons(),
                order.unitPrice(), order.totalAmount(), order.platformFeeBps(), order.escrowTxnNo(),
                order.feeTier(), consumedLessons, order.packageLessons() - consumedLessons - pendingArbitrationLessons,
                pendingArbitrationLessons, lessons);
    }
}
