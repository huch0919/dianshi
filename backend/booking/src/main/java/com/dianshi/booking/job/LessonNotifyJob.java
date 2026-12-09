package com.dianshi.booking.job;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.booking.domain.Lesson;
import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.common.mq.OutboxPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 课次订阅提醒扫描（T058）：开课提醒 LESSON_REMINDER 与确认消课催办 CONFIRM_LESSON_NUDGE。
 *
 * <ul>
 *   <li>开课提醒：status=SCHEDULED 且 scheduled_start 落在 [now, now+窗口分钟] 的课次；</li>
 *   <li>确认催办：status=PENDING_CONFIRM 且 confirm_deadline 落在 [now, now+窗口小时] 的课次；</li>
 *   <li>只写 outbox（发布 LESSON_* 事件），<b>不推进任何课次状态</b>；</li>
 *   <li>重复控制：窗口大于扫描间隔会重复发布同一课次的事件，由 ops 订阅消息服务的
 *       Redis 去重键（notify:{eventType}:{accountNo}:{bizRef}，24h）兜底只下发一次，不额外建表；</li>
 *   <li>开关 {@code dianshi.lesson.notify-scan-enabled}（默认开启），间隔
 *       {@code dianshi.lesson.notify-scan-interval-ms}（默认 60s），写法照 ConfirmTimeoutJob。</li>
 * </ul>
 */
@Component
public class LessonNotifyJob {

    private static final Logger log = LoggerFactory.getLogger(LessonNotifyJob.class);

    private final LessonRepository lessonRepository;
    private final OutboxPublisher outboxPublisher;
    private final boolean scanEnabled;
    private final long reminderWindowMinutes;
    private final long nudgeWindowHours;

    public LessonNotifyJob(LessonRepository lessonRepository,
                           OutboxPublisher outboxPublisher,
                           @Value("${dianshi.lesson.notify-scan-enabled:true}") boolean scanEnabled,
                           @Value("${dianshi.lesson.reminder-window-minutes:60}") long reminderWindowMinutes,
                           @Value("${dianshi.lesson.nudge-window-hours:24}") long nudgeWindowHours) {
        this.lessonRepository = lessonRepository;
        this.outboxPublisher = outboxPublisher;
        this.scanEnabled = scanEnabled;
        this.reminderWindowMinutes = reminderWindowMinutes;
        this.nudgeWindowHours = nudgeWindowHours;
    }

    @Scheduled(fixedDelayString = "${dianshi.lesson.notify-scan-interval-ms:60000}")
    public void scheduledScan() {
        if (!scanEnabled) {
            return;
        }
        int published = scan(Instant.now());
        if (published > 0) {
            log.info("课次提醒扫描完成，本次发布事件数={}", published);
        }
    }

    /** 扫描并发布两类提醒事件，返回本次发布数（不做状态推进）。 */
    public int scan(Instant now) {
        int published = 0;
        List<Lesson> upcoming = lessonRepository.listByStatusStartBetween(
                LessonStates.SCHEDULED, now, now.plus(Duration.ofMinutes(reminderWindowMinutes)));
        for (Lesson lesson : upcoming) {
            outboxPublisher.publish("LESSON_REMINDER", lesson.lessonNo(), reminderPayload(lesson));
            published++;
        }
        List<Lesson> dueConfirm = lessonRepository.listByStatusDeadlineBetween(
                LessonStates.PENDING_CONFIRM, now, now.plus(Duration.ofHours(nudgeWindowHours)));
        for (Lesson lesson : dueConfirm) {
            outboxPublisher.publish("CONFIRM_LESSON_NUDGE", lesson.lessonNo(), nudgePayload(lesson));
            published++;
        }
        return published;
    }

    /** LESSON_REMINDER 载荷：lessonNo/orderNo/startAt（ISO-8601），消费端据此解析接收人。 */
    private static Map<String, Object> reminderPayload(Lesson lesson) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "LESSON_REMINDER");
        payload.put("lessonNo", lesson.lessonNo());
        payload.put("orderNo", lesson.orderNo());
        payload.put("startAt", lesson.scheduledStart().toString());
        payload.put("occurredAt", Instant.now().toString());
        return payload;
    }

    /** CONFIRM_LESSON_NUDGE 载荷：lessonNo/orderNo/deadline（ISO-8601）。 */
    private static Map<String, Object> nudgePayload(Lesson lesson) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "CONFIRM_LESSON_NUDGE");
        payload.put("lessonNo", lesson.lessonNo());
        payload.put("orderNo", lesson.orderNo());
        payload.put("deadline", lesson.confirmDeadline().toString());
        payload.put("occurredAt", Instant.now().toString());
        return payload;
    }
}
