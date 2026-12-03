package com.dianshi.booking.event;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

/**
 * 退款失败事件路由（T098 下半段）：MqConfig 按 supportedEventType 精确匹配分发，
 * REFUND_FAILED 由本处理器认领后委托 {@link RefundEventListener#handleFailed}（二事件共用一个监听器）。
 */
@Component
public class RefundFailedEventListener implements MqEventHandler {

    private final RefundEventListener refundEventListener;

    public RefundFailedEventListener(RefundEventListener refundEventListener) {
        this.refundEventListener = refundEventListener;
    }

    @Override
    public String supportedEventType() {
        return "REFUND_FAILED";
    }

    @Override
    public void handle(JsonNode payload) {
        refundEventListener.handleFailed(payload);
    }
}
