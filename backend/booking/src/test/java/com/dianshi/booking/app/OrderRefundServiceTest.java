package com.dianshi.booking.app;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.booking.statemachine.OrderStates;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.settlement.port.SettlementPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T061 booking 半验收：退款额 =（套餐课时 − 已消 − 待仲裁）× 单价；
 * 待仲裁课次金额不返还；订单仅推进 REFUNDING，不直接改 REFUNDED；
 * 重复请求走 orderNo:refund 幂等回执。
 */
class OrderRefundServiceTest {

    private static final String ORDER_NO = "O-T061";
    private static final long GUARDIAN = 42L;

    private OrderRepository orderRepository;
    private LessonRepository lessonRepository;
    private SettlementPort settlementPort;
    private OrderRefundService service;

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        lessonRepository = mock(LessonRepository.class);
        settlementPort = mock(SettlementPort.class);
        service = new OrderRefundService(orderRepository, lessonRepository, settlementPort);
    }

    @Test
    @DisplayName("退款额排除已消与待仲裁课次：(10−3−2)×1000=5000")
    void refundAmountExcludesConsumedAndArbitratingLessons() {
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStates.PARTIALLY_CONSUMED)));
        when(lessonRepository.countByOrderStatus(ORDER_NO,
                Set.of(LessonStates.CONFIRMED, LessonStates.SETTLED))).thenReturn(3L);
        when(lessonRepository.countByOrderStatus(ORDER_NO,
                Set.of(LessonStates.PENDING_ARBITRATION))).thenReturn(2L);
        when(orderRepository.updateStatus(ORDER_NO, OrderStates.PARTIALLY_CONSUMED, OrderStates.REFUNDING))
                .thenReturn(1);
        when(settlementPort.requestPartialRefund(ORDER_NO, 5000, "EFFECT"))
                .thenReturn(new SettlementPort.RefundTicket("RF-T061", 5000, "PROCESSING"));

        RefundView view = service.requestRefund(ORDER_NO, "EFFECT", GUARDIAN);

        assertThat(view.refundNo()).isEqualTo("RF-T061");
        assertThat(view.amount()).isEqualTo(5000);
        assertThat(view.status()).isEqualTo("PROCESSING");
        assertThat(view.expectedArrivalDays()).isEqualTo(3);
        verify(orderRepository).updateStatus(ORDER_NO, OrderStates.PARTIALLY_CONSUMED, OrderStates.REFUNDING);
        verify(orderRepository, never()).updateStatus(eq(ORDER_NO), any(), eq(OrderStates.REFUNDED));
        verify(settlementPort).requestPartialRefund(ORDER_NO, 5000, "EFFECT");
    }

    @Test
    @DisplayName("已 REFUNDING 的重复请求不重复置状态，直接幂等取回执")
    void duplicateRequestReusesIdempotentTicket() {
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStates.REFUNDING)));
        when(lessonRepository.countByOrderStatus(eq(ORDER_NO), any())).thenReturn(0L);
        when(settlementPort.requestPartialRefund(ORDER_NO, 10000, "OTHER"))
                .thenReturn(new SettlementPort.RefundTicket("RF-T061-DUP", 10000, "PROCESSING"));

        RefundView view = service.requestRefund(ORDER_NO, "OTHER", GUARDIAN);

        assertThat(view.refundNo()).isEqualTo("RF-T061-DUP");
        verify(orderRepository, never()).updateStatus(any(), any(), any());
    }

    @Test
    @DisplayName("非可退状态返回 409，且不调用 settlement")
    void nonRefundableStatusRejected() {
        when(orderRepository.findByOrderNo(ORDER_NO)).thenReturn(Optional.of(order(OrderStates.COMPLETED)));

        assertThatThrownBy(() -> service.requestRefund(ORDER_NO, "EFFECT", GUARDIAN))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).errorCode()).isEqualTo(ErrorCode.CONFLICT));
        verify(settlementPort, never()).requestPartialRefund(any(), anyLong(), any());
    }

    @Test
    @DisplayName("非法退款原因返回 400")
    void invalidReasonRejected() {
        assertThatThrownBy(() -> service.requestRefund(ORDER_NO, "UNKNOWN", GUARDIAN))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    private static Order order(OrderStates status) {
        return new Order(1L, ORDER_NO, GUARDIAN, 101L, 201L, 10, 1000, 10000,
                1000, "T1", status, null, null, null, Instant.now());
    }
}
