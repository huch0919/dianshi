package com.dianshi.booking.statemachine;

import java.util.EnumSet;
import java.util.Map;

import com.dianshi.common.statemachine.TransitionGuard;

/**
 * 课时包订单状态机（T041，契约 parent-api Order.status 八态全部入表，data-model §6）。
 * <p>
 * 允许的有向边（白名单之外的迁移抛 {@code IllegalStateTransitionException}，40904）：
 * <pre>
 * CREATED → {PAID, IN_ESCROW, REFUNDING, CLOSED}
 * PAID → {IN_ESCROW, REFUNDING, CLOSED}
 * IN_ESCROW → {PARTIALLY_CONSUMED, REFUNDING, CLOSED}
 * PARTIALLY_CONSUMED → {COMPLETED, REFUNDING, CLOSED}
 * COMPLETED → {CLOSED}
 * REFUNDING → {REFUNDED, CLOSED}
 * REFUNDED → {}（终态）
 * CLOSED → {}（终态）
 * </pre>
 * M3 仅提供 CREATED→PAID→IN_ESCROW 的托管入账推进（OrderService.markEscrowDeposited，
 * 供 EscrowEventListener 调用）；<b>不提供任何把订单置为 REFUNDING/REFUNDED 的公开业务方法</b>——
 * 退款事件监听器在 M4 依托 settlement 发布的 RefundRequested/RefundCompleted/RefundFailed 事件落地，
 * 此处仅为迁移表预留白名单边；REFUNDED/CLOSED 终态无出边。
 */
public enum OrderStates {

    CREATED, PAID, IN_ESCROW, PARTIALLY_CONSUMED, COMPLETED, REFUNDING, REFUNDED, CLOSED;

    private static final TransitionGuard<OrderStates> GUARD = TransitionGuard.of(OrderStates.class, Map.of(
            CREATED, EnumSet.of(PAID, IN_ESCROW, REFUNDING, CLOSED),
            PAID, EnumSet.of(IN_ESCROW, REFUNDING, CLOSED),
            IN_ESCROW, EnumSet.of(PARTIALLY_CONSUMED, REFUNDING, CLOSED),
            PARTIALLY_CONSUMED, EnumSet.of(COMPLETED, REFUNDING, CLOSED),
            COMPLETED, EnumSet.of(CLOSED),
            REFUNDING, EnumSet.of(REFUNDED, CLOSED),
            REFUNDED, EnumSet.noneOf(OrderStates.class),
            CLOSED, EnumSet.noneOf(OrderStates.class)));

    /** 迁移白名单守卫（供测试与监听器断言）。 */
    public static TransitionGuard<OrderStates> guard() {
        return GUARD;
    }

    /** 白名单之外的迁移抛 {@code IllegalStateTransitionException}。 */
    public static void assertTransition(OrderStates from, OrderStates to) {
        GUARD.assertTransition(from, to);
    }
}
