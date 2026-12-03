package com.dianshi.booking.event;

import java.util.EnumSet;

import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.booking.statemachine.OrderStates;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 结算完成事件监听（T097）：settlement 每生成一笔课次结算流水即发布 SETTLE_COMPLETED，
 * booking 侧据此幂等推进 lesson.status=SETTLED 与 order.status（settlement 不写业务状态）。
 * <ul>
 *   <li>课次：markSettledTry 条件推进 CONFIRMED→SETTLED；非 CONFIRMED（乱序/重复事件）记 warn
 *       跳过，不抛错（MQ 消费端不会无谓重投）；</li>
 *   <li>订单：按已消课数（CONFIRMED+SETTLED）推进——未满 package_lessons 推进
 *       IN_ESCROW→PARTIALLY_CONSUMED（0 行 = 已到，幂等跳过）；满额先合法推进中间态
 *       IN_ESCROW→PARTIALLY_CONSUMED 再 PARTIALLY_CONSUMED→COMPLETED。<b>不跳过中间态</b>：
 *       PARTIALLY_CONSUMED 未到时不直接 COMPLETED（条件推进 0 行即放弃，等待中间态先落地）；</li>
 *   <li>重复投递：条件推进 0 行，已到状态不变（幂等）。</li>
 * </ul>
 */
@Component
public class SettlementEventListener implements MqEventHandler {

    private static final Logger log = LoggerFactory.getLogger(SettlementEventListener.class);

    private final LessonRepository lessonRepository;
    private final OrderRepository orderRepository;

    public SettlementEventListener(LessonRepository lessonRepository, OrderRepository orderRepository) {
        this.lessonRepository = lessonRepository;
        this.orderRepository = orderRepository;
    }

    @Override
    public String supportedEventType() {
        return "SETTLE_COMPLETED";
    }

    @Override
    public void handle(JsonNode payload) {
        String lessonNo = payload.path("lessonNo").asText(null);
        String orderNo = payload.path("orderNo").asText(null);
        if (lessonNo != null && !lessonNo.isBlank()) {
            settleLesson(lessonNo);
        }
        if (orderNo != null && !orderNo.isBlank()) {
            advanceOrder(orderNo);
        }
    }

    // ---------------------------------------------------------------- helpers

    private void settleLesson(String lessonNo) {
        if (lessonRepository.markSettledTry(lessonNo) == 0) {
            log.warn("课次未处于 CONFIRMED，跳过 SETTLED 推进（乱序/重复事件防御）lessonNo={}", lessonNo);
        }
    }

    private void advanceOrder(String orderNo) {
        Order order = orderRepository.findByOrderNo(orderNo).orElse(null);
        if (order == null) {
            log.warn("订单不存在，跳过订单推进 orderNo={}", orderNo);
            return;
        }
        long consumed = lessonRepository.countByOrderStatus(orderNo,
                EnumSet.of(LessonStates.CONFIRMED, LessonStates.SETTLED));
        if (consumed >= order.packageLessons()) {
            // 满额：先合法落地中间态（0 行 = 已到），再推进 COMPLETED；绝不 IN_ESCROW 直跳 COMPLETED
            orderRepository.updateStatus(orderNo, OrderStates.IN_ESCROW, OrderStates.PARTIALLY_CONSUMED);
            orderRepository.updateStatus(orderNo, OrderStates.PARTIALLY_CONSUMED, OrderStates.COMPLETED);
        } else {
            orderRepository.updateStatus(orderNo, OrderStates.IN_ESCROW, OrderStates.PARTIALLY_CONSUMED);
        }
    }
}
