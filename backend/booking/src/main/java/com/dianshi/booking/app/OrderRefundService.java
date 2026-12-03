package com.dianshi.booking.app;

import java.util.EnumSet;
import java.util.Set;

import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.booking.statemachine.OrderStates;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.settlement.port.SettlementPort;
import org.springframework.stereotype.Service;

/**
 * 未消课部分退款申请（T061 booking 半，契约 POST /v1/orders/{orderNo}/refunds，202）。
 * <ul>
 *   <li>归属校验：订单 guardian_account_id 必须等于当前账号；</li>
 *   <li>可退状态：仅 IN_ESCROW/PARTIALLY_CONSUMED（其余 CONFLICT「当前状态不可退款」）；
 *       订单先经 guard 推进 REFUNDING（白名单边 IN_ESCROW/PARTIALLY_CONSUMED→REFUNDING），
 *       再经 settlement 端口受理（T061 settlement 半段：以 orderNo:refund 幂等建 refund_record）；</li>
 *   <li>金额：refundable = (package_lessons − 已消 − 待仲裁) × unit_price。<b>待仲裁课次金额
 *       单独扣减不退</b>——其归属（结算给教师还是退款）等待 M7 仲裁裁定后处置，本申请不预退；</li>
 *   <li>幂等：重复请求（订单已 REFUNDING）不重复置状态，直接以幂等键 orderNo:refund 调端口
 *       返回既有 ticket（settlement 同键返回同一退款单）；并发下 updateStatus 0 行同理；</li>
 *   <li>最终 REFUNDED 由 REFUND_COMPLETED 事件回写（RefundEventListener，T098）。</li>
 * </ul>
 */
@Service
public class OrderRefundService {

    /** 契约 refunds 请求 reasonCode 枚举。 */
    private static final Set<String> REASON_CODES = Set.of("SWITCH_TEACHER", "SCHEDULE_CONFLICT", "EFFECT", "OTHER");

    private final OrderRepository orderRepository;
    private final LessonRepository lessonRepository;
    private final SettlementPort settlementPort;

    public OrderRefundService(OrderRepository orderRepository,
                              LessonRepository lessonRepository,
                              SettlementPort settlementPort) {
        this.orderRepository = orderRepository;
        this.lessonRepository = lessonRepository;
        this.settlementPort = settlementPort;
    }

    /** 申请退费（仅未消课部分），返回退款受理回执（202）。 */
    public RefundView requestRefund(String orderNo, String reasonCode, long guardianAccountId) {
        if (reasonCode == null || reasonCode.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少退款原因 reasonCode");
        }
        if (!REASON_CODES.contains(reasonCode)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "退款原因不合法：" + reasonCode);
        }
        Order order = requireOwnedOrder(orderNo, guardianAccountId);
        OrderStates status = order.status();
        long refundableAmount = refundableAmount(order);
        if (status == OrderStates.REFUNDING) {
            // 幂等：已受理过的重复请求直接取既有回执，不重复置状态
            return viewOf(settlementPort.requestPartialRefund(orderNo, refundableAmount, reasonCode));
        }
        if (status != OrderStates.IN_ESCROW && status != OrderStates.PARTIALLY_CONSUMED) {
            throw new BusinessException(ErrorCode.CONFLICT, "当前状态不可退款：" + status);
        }
        OrderStates.assertTransition(status, OrderStates.REFUNDING);
        if (orderRepository.updateStatus(orderNo, status, OrderStates.REFUNDING) == 0) {
            // 并发下另一请求已置 REFUNDING：端口以 orderNo:refund 幂等，直接取回执
            return viewOf(settlementPort.requestPartialRefund(orderNo, refundableAmount, reasonCode));
        }
        return viewOf(settlementPort.requestPartialRefund(orderNo, refundableAmount, reasonCode));
    }

    // ---------------------------------------------------------------- helpers

    /**
     * 可退金额 = (package_lessons − 已消 − 待仲裁) × unit_price（订单快照单价）。
     * 已消 = count(CONFIRMED, SETTLED)；待仲裁 = count(PENDING_ARBITRATION)——待仲裁课次
     * 金额单独扣减不退，M7 仲裁后按裁定结算或退款处置。
     */
    private long refundableAmount(Order order) {
        long consumed = lessonRepository.countByOrderStatus(order.orderNo(),
                EnumSet.of(LessonStates.CONFIRMED, LessonStates.SETTLED));
        long arbitrating = lessonRepository.countByOrderStatus(order.orderNo(),
                EnumSet.of(LessonStates.PENDING_ARBITRATION));
        return (order.packageLessons() - consumed - arbitrating) * order.unitPrice();
    }

    private Order requireOwnedOrder(String orderNo, long guardianAccountId) {
        Order order = orderRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "订单不存在：" + orderNo));
        if (order.guardianAccountId() != guardianAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问他人订单");
        }
        return order;
    }

    /** 承诺到账工作日数固定 3（契约 Refund.expectedArrivalDays 默认值）。 */
    private static RefundView viewOf(SettlementPort.RefundTicket ticket) {
        return new RefundView(ticket.refundNo(), ticket.amount(), ticket.status(), 3);
    }
}
