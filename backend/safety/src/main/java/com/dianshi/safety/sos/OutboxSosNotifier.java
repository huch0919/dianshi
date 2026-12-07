package com.dianshi.safety.sos;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.dianshi.common.mq.OutboxPublisher;

/**
 * 基于本地消息表（notify 主题）的双通道求助通知（T081）。
 * <p>
 * 只落一条 {@code SOS_TRIGGERED} 事件到 outbox：家长端与运营端分别消费 notify 主题，
 * 事务性写入保证求助落库与通知不丢失；投递成功即视为两条通道均已受理。
 */
@Component
public class OutboxSosNotifier implements SosNotifier {

    /** 求助通知事件类型（不以 LESSON_/SETTLE/REFUND 开头，路由到 notify 主题）。 */
    public static final String EVENT_SOS_TRIGGERED = "SOS_TRIGGERED";

    private final OutboxPublisher outboxPublisher;

    public OutboxSosNotifier(OutboxPublisher outboxPublisher) {
        this.outboxPublisher = outboxPublisher;
    }

    @Override
    public Notification notify(String sosNo, String lessonNo, Instant triggeredAt,
                               double latitude, double longitude) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sosNo", sosNo);
        payload.put("lessonNo", lessonNo);
        payload.put("triggeredAt", triggeredAt.toString());
        payload.put("latitude", latitude);
        payload.put("longitude", longitude);
        payload.put("channels", new String[]{"GUARDIAN", "OPS"});
        outboxPublisher.publish(EVENT_SOS_TRIGGERED, sosNo, payload);
        return new Notification(true, true);
    }
}
