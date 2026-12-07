package com.dianshi.bootstrap.adapters;

import java.util.EnumSet;
import java.util.List;

import com.dianshi.booking.app.OrderRefundService;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.OrderStates;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.ops.action.InFlightRefundPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 适配 ops 的在途退款端口到 booking 的未消课退款（T089）。
 * <p>冻结/清退教师后，其名下 IN_ESCROW/PARTIALLY_CONSUMED 订单按未消课部分发起退款；
 * 单笔失败仅告警，不影响其余订单。</p>
 */
@Component
public class InFlightRefundAdapter implements InFlightRefundPort {

    private static final Logger log = LoggerFactory.getLogger(InFlightRefundAdapter.class);

    private final TeacherRepository teacherRepository;
    private final OrderRepository orderRepository;
    private final OrderRefundService orderRefundService;

    public InFlightRefundAdapter(TeacherRepository teacherRepository,
                                 OrderRepository orderRepository,
                                 OrderRefundService orderRefundService) {
        this.teacherRepository = teacherRepository;
        this.orderRepository = orderRepository;
        this.orderRefundService = orderRefundService;
    }

    @Override
    public int refundUnconsumedPackages(String teacherNo) {
        long teacherId = teacherRepository.findIdByTeacherNo(teacherNo).orElse(-1L);
        if (teacherId < 0) {
            return 0;
        }
        List<Order> orders = orderRepository.listByTeacher(teacherId).stream()
                .filter(order -> EnumSet.of(OrderStates.IN_ESCROW, OrderStates.PARTIALLY_CONSUMED)
                        .contains(order.status()))
                .toList();
        int refunding = 0;
        for (Order order : orders) {
            try {
                orderRefundService.requestRefund(order.orderNo(), "OTHER", order.guardianAccountId());
                refunding++;
            } catch (BusinessException ex) {
                log.warn("处置退款失败（跳过）orderNo={} reason={}", order.orderNo(), ex.getMessage());
            }
        }
        return refunding;
    }
}
