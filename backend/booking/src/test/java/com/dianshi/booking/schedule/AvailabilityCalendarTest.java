package com.dianshi.booking.schedule;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.dianshi.booking.domain.TrialLesson;
import com.dianshi.booking.domain.TrialLessonRepository;
import com.dianshi.booking.statemachine.TrialStates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * T046：排课日历双向冲突校验——教师占用与学生占用两种冲突、均空闲时放行。
 */
class AvailabilityCalendarTest {

    private static final Instant START = Instant.parse("2026-12-02T10:00:00Z");
    private static final Instant END = Instant.parse("2026-12-02T11:00:00Z");

    private TrialLessonRepository trialLessonRepository;
    private AvailabilityCalendar calendar;

    @BeforeEach
    void setUp() {
        trialLessonRepository = mock(TrialLessonRepository.class);
        calendar = new AvailabilityCalendar(trialLessonRepository);
        when(trialLessonRepository.listByTeacherAndTimeRange(anyLong(), any(Instant.class), any(Instant.class)))
                .thenReturn(List.of());
        when(trialLessonRepository.listByStudentAndTimeRange(anyLong(), any(Instant.class), any(Instant.class)))
                .thenReturn(List.of());
    }

    @Test
    void teacherOccupiedSlotUnavailable() {
        when(trialLessonRepository.listByTeacherAndTimeRange(eq(201L), any(Instant.class), any(Instant.class)))
                .thenReturn(List.of(trial("TR-BUSY", 999L, 201L)));

        AvailabilityCalendar.ConflictCheck check = calendar.check(201L, 101L, START, END);

        assertThat(check.available()).isFalse();
        assertThat(check.reason()).contains("教师").contains("TR-BUSY");
    }

    @Test
    void studentOccupiedSlotUnavailable() {
        when(trialLessonRepository.listByStudentAndTimeRange(eq(101L), any(Instant.class), any(Instant.class)))
                .thenReturn(List.of(trial("TR-MINE", 101L, 888L)));

        AvailabilityCalendar.ConflictCheck check = calendar.check(201L, 101L, START, END);

        assertThat(check.available()).isFalse();
        assertThat(check.reason()).contains("学生").contains("TR-MINE");
    }

    @Test
    void bothSidesFreeAllowsBooking() {
        AvailabilityCalendar.ConflictCheck check = calendar.check(201L, 101L, START, END);

        assertThat(check.available()).isTrue();
        assertThat(check.reason()).isNull();
    }

    private static TrialLesson trial(String trialNo, long studentId, long teacherId) {
        return new TrialLesson(null, trialNo, studentId, teacherId, null,
                START, END, "ONLINE", 7500L, TrialStates.BOOKED, true, null, null, null, null);
    }
}
