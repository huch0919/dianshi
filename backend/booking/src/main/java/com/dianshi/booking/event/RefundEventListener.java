package com.dianshi.booking.event;

import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.OrderStates;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 退款完成事件监听（T098 上半段）：settlement 托管方退款成功后发布 REFUND_COMPLETED{orderNo,
 * refundNo, amount}，booking 据此推进订单 REFUNDING→REFUNDED。
 * <ul>
 *   <li>orderNo 非空才推进；REFUNDING→REFUNDED 为白名单边（先 guard 断言再条件推进）；</li>
 *   <li>0 行幂等跳过：订单已 REFUNDED/CLOSED 或非 REFUNDING 时不变——同一 refundNo 重复消费
 *       只生效一次；</li>
 *   <li>REFUND_FAILED 由 {@link RefundFailedEventListener} 路由到本类 {@link #handleFailed}。</li>
 * </ul>
 */
@Component
public class RefundEventListener implements MqEventHandler {

    private static final Logger log = LoggerFactory.getLogger(RefundEventListener.class);

    private final OrderRepository orderRepository;

    public RefundEventListener(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    @Override
    public String supportedEventType() {
        return "REFUND_COMPLETED";
    }

    @Override
    public void handle(JsonNode payload) {
        String orderNo = payload.path("orderNo").asText(null);
        String refundNo = payload.path("refundNo").asText(null);
        if (orderNo == null || orderNo.isBlank()) {
            log.warn("REFUND_COMPLETED 缺少 orderNo，跳过 refundNo={}", refundNo);
            return;
        }
        OrderStates.assertTransition(OrderStates.REFUNDING, OrderStates.REFUNDED);
        if (orderRepository.updateStatus(orderNo, OrderStates.REFUNDING, OrderStates.REFUNDED) == 0) {
            log.info("订单未处于 REFUNDING，REFUND_COMPLETED 幂等跳过（同一 refundNo 重复消费只生效一次）"
                    + "orderNo={} refundNo={}", orderNo, refundNo);
        }
    }

    /**
     * 退款失败（T098 下半段，经 {@link RefundFailedEventListener} 路由）：订单保持 REFUNDING
     * （无状态变更），仅记失败原因留痕；补偿待办由 settlement 侧 T112 生成 ops_case 走人工/运营补偿。
     */
    public void handleFailed(JsonNode payload) {
        String orderNo = payload.path("orderNo").asText(null);
        String failCode = payload.path("failCode").asText(null);
        log.warn("退款失败，订单保持 REFUNDING 待补偿（ops_case 由 settlement T112 生成）orderNo={} failCode={}",
                orderNo, failCode);
    }
}
