package com.dianshi.booking.statemachine;

import com.dianshi.common.error.IllegalStateTransitionException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T041：订单状态机验收——非法迁移拒绝（REFUNDED→PAID 必抛）、终态无出边、
 * 迁移表覆盖契约全部八态。
 */
class OrderStatesTest {

    @Test
    void refundedToPaidIsRejected() {
        assertThatThrownBy(() -> OrderStates.assertTransition(OrderStates.REFUNDED, OrderStates.PAID))
                .as("退款终态不可逆，REFUNDED→PAID 必抛")
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void terminalStatesHaveNoOutgoingEdges() {
        assertThat(OrderStates.guard().targetsOf(OrderStates.REFUNDED)).isEmpty();
        assertThat(OrderStates.guard().targetsOf(OrderStates.CLOSED)).isEmpty();
        assertThatThrownBy(() -> OrderStates.assertTransition(OrderStates.REFUNDED, OrderStates.CLOSED))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> OrderStates.assertTransition(OrderStates.CLOSED, OrderStates.CLOSED))
                .as("终态连自迁移也不允许")
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void transitionTableCoversAllContractStates() {
        // 契约 Order.status 八态全部出现在迁移表（含终态空出边）
        assertThat(OrderStates.guard().targetsOf(OrderStates.CREATED))
                .containsExactlyInAnyOrder(OrderStates.PAID, OrderStates.IN_ESCROW,
                        OrderStates.REFUNDING, OrderStates.CLOSED);
        assertThat(OrderStates.guard().targetsOf(OrderStates.PAID))
                .containsExactlyInAnyOrder(OrderStates.IN_ESCROW, OrderStates.REFUNDING, OrderStates.CLOSED);
        assertThat(OrderStates.guard().targetsOf(OrderStates.IN_ESCROW))
                .containsExactlyInAnyOrder(OrderStates.PARTIALLY_CONSUMED, OrderStates.REFUNDING,
                        OrderStates.CLOSED);
        assertThat(OrderStates.guard().targetsOf(OrderStates.PARTIALLY_CONSUMED))
                .containsExactlyInAnyOrder(OrderStates.COMPLETED, OrderStates.REFUNDING, OrderStates.CLOSED);
        assertThat(OrderStates.guard().targetsOf(OrderStates.COMPLETED))
                .containsExactly(OrderStates.CLOSED);
        assertThat(OrderStates.guard().targetsOf(OrderStates.REFUNDING))
                .containsExactlyInAnyOrder(OrderStates.REFUNDED, OrderStates.CLOSED);
        assertThat(OrderStates.guard().targetsOf(OrderStates.REFUNDED)).isEmpty();
        assertThat(OrderStates.guard().targetsOf(OrderStates.CLOSED)).isEmpty();
    }

    @Test
    void declaredEdgesAreAllowed() {
        // 正向主链路：CREATED→PAID→IN_ESCROW→PARTIALLY_CONSUMED→COMPLETED→CLOSED
        assertThatCode(() -> {
            OrderStates.assertTransition(OrderStates.CREATED, OrderStates.PAID);
            OrderStates.assertTransition(OrderStates.PAID, OrderStates.IN_ESCROW);
            OrderStates.assertTransition(OrderStates.IN_ESCROW, OrderStates.PARTIALLY_CONSUMED);
            OrderStates.assertTransition(OrderStates.PARTIALLY_CONSUMED, OrderStates.COMPLETED);
            OrderStates.assertTransition(OrderStates.COMPLETED, OrderStates.CLOSED);
        }).doesNotThrowAnyException();
        // 旁路边：任意未终态可入退款与关闭（M4 事件监听器落地退款推进）
        assertThatCode(() -> {
            OrderStates.assertTransition(OrderStates.CREATED, OrderStates.IN_ESCROW);
            OrderStates.assertTransition(OrderStates.PAID, OrderStates.CLOSED);
            OrderStates.assertTransition(OrderStates.IN_ESCROW, OrderStates.REFUNDING);
            OrderStates.assertTransition(OrderStates.PARTIALLY_CONSUMED, OrderStates.REFUNDING);
            OrderStates.assertTransition(OrderStates.REFUNDING, OrderStates.REFUNDED);
        }).doesNotThrowAnyException();
    }

    @Test
    void undeclaredEdgesAreRejected() {
        assertThatThrownBy(() -> OrderStates.assertTransition(OrderStates.COMPLETED, OrderStates.PAID))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> OrderStates.assertTransition(OrderStates.IN_ESCROW, OrderStates.CREATED))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> OrderStates.assertTransition(OrderStates.CLOSED, OrderStates.PAID))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> OrderStates.assertTransition(OrderStates.CREATED, OrderStates.COMPLETED))
                .as("跨阶段跳级不在白名单")
                .isInstanceOf(IllegalStateTransitionException.class);
    }
}
