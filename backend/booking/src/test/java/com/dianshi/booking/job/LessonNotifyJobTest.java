package com.dianshi.booking.job;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.dianshi.booking.domain.Lesson;
import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.common.mq.OutboxPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * T058：课次提醒扫描任务验收（仓储与 outbox 均为桩，不依赖数据库）。
 *
 * <ul>
 *   <li>即将开课（SCHEDULED 且 startAt 在窗口内）发布 LESSON_REMINDER；</li>
 *   <li>待确认且 deadline 在窗口内发布 CONFIRM_LESSON_NUDGE；</li>
 *   <li>只写 outbox，不推进课次状态；开关关闭时不扫描。</li>
 * </ul>
 */
class LessonNotifyJobTest {

    private static final Instant NOW = Instant.parse("2026-12-09T10:00:00Z");

    private LessonRepository lessonRepository;
    private OutboxPublisher outboxPublisher;
    private LessonNotifyJob job;

    @BeforeEach
    void setUp() {
        lessonRepository = mock(LessonRepository.class);
        outboxPublisher = mock(OutboxPublisher.class);
        job = new LessonNotifyJob(lessonRepository, outboxPublisher, true, 60, 24);
    }

    @Test
    @DisplayName("即将开课与待确认课次分别发布提醒事件，载荷含业务引用")
    void scanPublishesBothKindsOfEvents() {
        Lesson upcoming = lesson("L001", "O001", LessonStates.SCHEDULED,
                NOW.plusSeconds(1800), NOW.plusSeconds(7200));
        Lesson confirmDue = lesson("L002", "O002", LessonStates.PENDING_CONFIRM,
                NOW.minusSeconds(3600), NOW.plusSeconds(3600));
        when(lessonRepository.listByStatusStartBetween(
                eq(LessonStates.SCHEDULED), eq(NOW), eq(NOW.plusSeconds(3600))))
                .thenReturn(List.of(upcoming));
        when(lessonRepository.listByStatusDeadlineBetween(
                eq(LessonStates.PENDING_CONFIRM), eq(NOW), eq(NOW.plusSeconds(86400))))
                .thenReturn(List.of(confirmDue));

        int published = job.scan(NOW);

        assertThat(published).isEqualTo(2);
        ArgumentCaptor<Object> reminderCaptor = ArgumentCaptor.forClass(Object.class);
        verify(outboxPublisher).publish(eq("LESSON_REMINDER"), eq("L001"), reminderCaptor.capture());
        Map<String, Object> reminder = (Map<String, Object>) reminderCaptor.getValue();
        assertThat(reminder.get("eventType")).isEqualTo("LESSON_REMINDER");
        assertThat(reminder.get("lessonNo")).isEqualTo("L001");
        assertThat(reminder.get("orderNo")).isEqualTo("O001");
        assertThat(reminder.get("startAt")).isEqualTo(upcoming.scheduledStart().toString());

        ArgumentCaptor<Object> nudgeCaptor = ArgumentCaptor.forClass(Object.class);
        verify(outboxPublisher).publish(eq("CONFIRM_LESSON_NUDGE"), eq("L002"), nudgeCaptor.capture());
        Map<String, Object> nudge = (Map<String, Object>) nudgeCaptor.getValue();
        assertThat(nudge.get("lessonNo")).isEqualTo("L002");
        assertThat(nudge.get("orderNo")).isEqualTo("O002");
        assertThat(nudge.get("deadline")).isEqualTo(confirmDue.confirmDeadline().toString());

        // 只投递事件，绝不推进课次状态
        verify(lessonRepository, never()).updateStatus(anyString(), any(), any());
    }

    @Test
    @DisplayName("开关关闭时不做任何扫描与发布")
    void disabledScanDoesNothing() {
        LessonNotifyJob disabled = new LessonNotifyJob(lessonRepository, outboxPublisher, false, 60, 24);

        disabled.scheduledScan();

        verifyNoInteractions(lessonRepository, outboxPublisher);
    }

    private static Lesson lesson(String lessonNo, String orderNo, LessonStates status,
                                 Instant scheduledStart, Instant confirmDeadline) {
        return new Lesson(1L, lessonNo, orderNo, 1, 20L, 30L, null, scheduledStart,
                scheduledStart.plusSeconds(3600), "ONLINE", null, confirmDeadline, null,
                status, null, null, null, NOW);
    }
}
