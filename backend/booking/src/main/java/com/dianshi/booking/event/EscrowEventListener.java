package com.dianshi.booking.event;

import com.dianshi.booking.app.OrderService;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 托管入账事件监听（T048 下半段的事件侧入口）：settlement 建账入账后发布
 * SETTLE_ESCROW_DEPOSITED，本监听器调用 {@link OrderService#markEscrowDeposited}
 * 推进订单 CREATED→PAID→IN_ESCROW 并回填 escrow_txn_no。
 * <p>
 * 处理异常打日志后原样抛出（不吞），由 MQ 消费端 RECONSUME_LATER 重投兜底；
 * markEscrowDeposited 幂等，重复事件安全。
 */
@Component
public class EscrowEventListener implements MqEventHandler {

    private static final Logger log = LoggerFactory.getLogger(EscrowEventListener.class);

    private final OrderService orderService;

    public EscrowEventListener(OrderService orderService) {
        this.orderService = orderService;
    }

    @Override
    public String supportedEventType() {
        return "SETTLE_ESCROW_DEPOSITED";
    }

    @Override
    public void handle(JsonNode payload) {
        String orderNo = payload.path("orderNo").asText(null);
        String escrowTxnNo = payload.path("escrowTxnNo").asText(null);
        try {
            orderService.markEscrowDeposited(orderNo, escrowTxnNo);
        } catch (RuntimeException ex) {
            // 不吞：MQ 会按 RECONSUME_LATER 重投，markEscrowDeposited 幂等可安全重试
            log.error("托管入账事件处理失败，等待 MQ 重投 orderNo={}", orderNo, ex);
            throw ex;
        }
    }
}
