package com.dianshi.bootstrap.adapters;

import java.util.EnumSet;

import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.ops.dispute.DisputeSettlementPort;
import com.dianshi.settlement.port.SettlementPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 适配 ops 争议超时裁决的资金处置（T085）：退款家长、教师不结算。
 * <p>教师不结算即不生成 LESSON_SETTLE 流水，决策本身已阻止结算申请，无需额外动作。</p>
 */
@Component
public class DisputeSettlementAdapter implements DisputeSettlementPort {

    private static final Logger log = LoggerFactory.getLogger(DisputeSettlementAdapter.class);

    private final OrderRepository orderRepository;
    private final LessonRepository lessonRepository;
    private final SettlementPort settlementPort;

    public DisputeSettlementAdapter(OrderRepository orderRepository,
                                    LessonRepository lessonRepository,
                                    SettlementPort settlementPort) {
        this.orderRepository = orderRepository;
        this.lessonRepository = lessonRepository;
        this.settlementPort = settlementPort;
    }

    @Override
    public void refundGuardian(String disputeNo, String orderNo) {
        Order order = orderRepository.findByOrderNo(orderNo).orElse(null);
        if (order == null) {
            log.warn("争议裁决退款跳过：订单不存在 disputeNo={} orderNo={}", disputeNo, orderNo);
            return;
        }
        long consumed = lessonRepository.countByOrderStatus(orderNo,
                EnumSet.of(LessonStates.CONFIRMED, LessonStates.SETTLED));
        long arbitrating = lessonRepository.countByOrderStatus(orderNo,
                EnumSet.of(LessonStates.PENDING_ARBITRATION));
        long refundable = (order.packageLessons() - consumed - arbitrating) * order.unitPrice();
        if (refundable <= 0) {
            log.info("争议裁决无可退金额 disputeNo={} orderNo={}", disputeNo, orderNo);
            return;
        }
        settlementPort.requestPartialRefund(orderNo, refundable, "OTHER");
    }

    @Override
    public void skipTeacherSettlement(String disputeNo, String orderNo) {
        log.info("争议裁决：教师不结算 disputeNo={} orderNo={}", disputeNo, orderNo);
    }
}
