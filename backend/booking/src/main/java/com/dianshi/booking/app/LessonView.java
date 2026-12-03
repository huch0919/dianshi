package com.dianshi.booking.app;

import java.time.Instant;

/**
 * 课次视图（契约 parent-api Lesson）：家长侧订单详情与消课确认响应。
 * status 八态与 noShow 三列（爽约认定可见性）随课次状态返回。
 */
public record LessonView(
        String lessonNo,
        int seqNo,
        String status,
        Instant scheduledStart,
        Instant confirmDeadline,
        String noShowParty,
        Instant noShowAt,
        Integer refundRatioBps) {
}
