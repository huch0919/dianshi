package com.dianshi.booking.app;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.booking.domain.NoShowParty;
import com.dianshi.booking.domain.TrialLesson;
import com.dianshi.booking.domain.TrialLessonRepository;
import com.dianshi.booking.schedule.AvailabilityCalendar;
import com.dianshi.booking.statemachine.TrialStates;
import com.dianshi.booking.web.TrialBookingCommand;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import com.dianshi.settlement.port.SettlementPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T045/T042/T109 服务层验收（Mockito，仓储全 mock；幂等引擎用与真实语义一致的仿真：
 * 同键同参重放首次结果、同键异参抛 409）。
 */
class TrialServiceTest {

    private static final Instant START = Instant.parse("2026-12-02T10:00:00Z");
    private static final Instant END = Instant.parse("2026-12-02T11:00:00Z");

    private DemandProfileRepository demandRepository;
    private StudentProfileRepository studentRepository;
    private TeacherRepository teacherRepository;
    private TrialLessonRepository trialLessonRepository;
    private SettlementPort settlementPort;
    private IdempotencyEngine idempotencyEngine;
    private TrialService service;

    private TrialBookingCommand cmd;

    @BeforeEach
    void setUp() {
        demandRepository = mock(DemandProfileRepository.class);
        studentRepository = mock(StudentProfileRepository.class);
        teacherRepository = mock(TeacherRepository.class);
        trialLessonRepository = mock(TrialLessonRepository.class);
        settlementPort = mock(SettlementPort.class);
        idempotencyEngine = mock(IdempotencyEngine.class);
        service = new TrialService(demandRepository, studentRepository, teacherRepository,
                trialLessonRepository, new AvailabilityCalendar(trialLessonRepository),
                settlementPort, idempotencyEngine, new ObjectMapper(), 5000);
        stubHappyPath();
        stubIdempotencyEngine();
        cmd = new TrialBookingCommand("D1", "T1", "M1", START, END, "ONLINE");
    }

    // ---------------------------------------------------------------- 幂等（T042）

    @Test
    void sameCommandReplaysSameTrialWithoutSecondInsert() throws Throwable {
        TrialView first = service.bookTrial(777L, cmd);
        TrialView second = service.bookTrial(777L, cmd);

        assertThat(second.trialNo()).isEqualTo(first.trialNo());
        assertThat(second.price()).isEqualTo(first.price());
        assertThat(first.status()).isEqualTo("BOOKED");
        verify(trialLessonRepository, times(1)).insert(any(TrialLesson.class));
    }

    @Test
    void sameStudentTeacherDifferentCommandConflicts() throws Throwable {
        service.bookTrial(777L, cmd);
        // 幂等键 trial:{studentNo}:{teacherNo} 绑定其他请求参数 → 409
        TrialBookingCommand differentCmd =
                new TrialBookingCommand("D1", "T1", "M1", START.plusSeconds(7200), END.plusSeconds(7200), "ONLINE");
        assertThatThrownBy(() -> service.bookTrial(777L, differentCmd))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode().httpStatus()).isEqualTo(409));
        verify(trialLessonRepository, times(1)).insert(any(TrialLesson.class));
    }

    // ---------------------------------------------------------------- 档期冲突（T046）

    @Test
    void teacherOccupiedSlotConflictsWithReason() throws Throwable {
        when(trialLessonRepository.listByTeacherAndTimeRange(eq(201L), any(Instant.class), any(Instant.class)))
                .thenReturn(List.of(trial("TR-BUSY", 999L, 201L, TrialStates.BOOKED)));

        assertThatThrownBy(() -> service.bookTrial(777L, cmd))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(ex.getMessage()).contains("教师");
                });
        verify(trialLessonRepository, never()).insert(any(TrialLesson.class));
    }

    @Test
    void studentOccupiedSlotConflictsWithReason() throws Throwable {
        when(trialLessonRepository.listByStudentAndTimeRange(eq(101L), any(Instant.class), any(Instant.class)))
                .thenReturn(List.of(trial("TR-BUSY", 101L, 888L, TrialStates.BOOKED)));

        assertThatThrownBy(() -> service.bookTrial(777L, cmd))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(ex.getMessage()).contains("学生");
                });
        verify(trialLessonRepository, never()).insert(any(TrialLesson.class));
    }

    // ---------------------------------------------------------------- 校验与定价（T045）

    @Test
    void teacherNotApprovedConflicts() throws Throwable {
        when(teacherRepository.findByTeacherNo("T1")).thenReturn(Optional.of(teacher(Teacher.VerifyStatus.PENDING, "ACTIVE")));
        assertThatThrownBy(() -> service.bookTrial(777L, cmd))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        verify(trialLessonRepository, never()).insert(any(TrialLesson.class));
    }

    @Test
    void teacherFrozenConflicts() throws Throwable {
        when(teacherRepository.findByTeacherNo("T1")).thenReturn(Optional.of(teacher(Teacher.VerifyStatus.APPROVED, "FROZEN")));
        assertThatThrownBy(() -> service.bookTrial(777L, cmd))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    void guardianMismatchForbidden() throws Throwable {
        assertThatThrownBy(() -> service.bookTrial(888L, cmd))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verify(trialLessonRepository, never()).insert(any(TrialLesson.class));
    }

    @Test
    void trialPriceIsHalfOfTeacherUnitPrice() throws Throwable {
        TrialView view = service.bookTrial(777L, cmd);
        assertThat(view.price()).as("15000 × 5000bps / 10000 = 7500").isEqualTo(7500L);
        assertThat(view.startAt()).isEqualTo(START);
        assertThat(view.endAt()).isEqualTo(END);
        assertThat(view.refundRatioBps()).isNull();

        ArgumentCaptor<TrialLesson> captor = ArgumentCaptor.forClass(TrialLesson.class);
        verify(trialLessonRepository).insert(captor.capture());
        TrialLesson inserted = captor.getValue();
        assertThat(inserted.status()).isEqualTo(TrialStates.BOOKED);
        assertThat(inserted.discountUsed()).isTrue();
        assertThat(inserted.matchNo()).isEqualTo("M1");
        assertThat(inserted.teacherId()).isEqualTo(201L);
        assertThat(inserted.studentId()).isEqualTo(101L);
    }

    @Test
    void duplicateDiscountInsertTranslatesToConflict() throws Throwable {
        // 幂等引擎仿真对同键同参重放，用不同时段绕开重放路径，让 uk 冲突直达仓储
        doThrow(new org.springframework.dao.DuplicateKeyException("uk_student_teacher_discount"))
                .when(trialLessonRepository).insert(any(TrialLesson.class));
        assertThatThrownBy(() -> service.bookTrial(777L, cmd))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(ex.getMessage()).contains("同一师生仅享一次试课优惠");
                });
    }

    // ---------------------------------------------------------------- 取消（T109 入口）

    @Test
    void cancelAheadOfTwoHourCutoffMarksCanceledWithFullRefund() {
        TrialLesson trial = trial("TR1", 101L, 201L, TrialStates.BOOKED);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));
        Instant now = START.minus(Duration.ofHours(3));

        TrialView view = service.cancelByGuardian("TR1", now);

        assertThat(view.status()).isEqualTo("CANCELED");
        assertThat(view.refundRatioBps()).isEqualTo(10000);
        verify(trialLessonRepository).markCanceled("TR1", 10000);
        verify(trialLessonRepository, never()).markNoShow(anyString(), any(), any(Instant.class), anyInt());
    }

    @Test
    void cancelExactlyAtTwoHourCutoffCountsAsAhead() {
        TrialLesson trial = trial("TR1", 101L, 201L, TrialStates.BOOKED);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));
        Instant now = START.minus(Duration.ofHours(2));

        TrialView view = service.cancelByGuardian("TR1", now);

        assertThat(view.status()).as("≥开课前 2h 按 CANCELED 处理").isEqualTo("CANCELED");
        assertThat(view.refundRatioBps()).isEqualTo(10000);
        verify(trialLessonRepository).markCanceled("TR1", 10000);
    }

    @Test
    void cancelWithinTwoHoursMarksGuardianNoShowWithHalfRefund() {
        TrialLesson trial = trial("TR1", 101L, 201L, TrialStates.BOOKED);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));
        Instant now = START.minus(Duration.ofMinutes(90));

        TrialView view = service.cancelByGuardian("TR1", now);

        assertThat(view.status()).isEqualTo("NO_SHOW_GUARDIAN");
        assertThat(view.noShowParty()).isEqualTo("GUARDIAN");
        assertThat(view.refundRatioBps()).isEqualTo(5000);
        verify(trialLessonRepository).markNoShow("TR1", NoShowParty.GUARDIAN, now, 5000);
        verify(trialLessonRepository, never()).markCanceled(anyString(), anyInt());
    }

    @Test
    void cancelNonBookedTrialConflicts() {
        TrialLesson trial = trial("TR1", 101L, 201L, TrialStates.STARTED);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));
        assertThatThrownBy(() -> service.cancelByGuardian("TR1", START.minus(Duration.ofHours(3))))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    // ---------------------------------------------------------------- 退款（202）

    @Test
    void refundTrialRequestsSettlementAndAdvancesToRefunded() {
        TrialLesson trial = new TrialLesson(null, "TR1", 101L, 201L, null, START, END, "ONLINE",
                10000L, TrialStates.COMPLETED, true, null, null, null, null);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));
        when(trialLessonRepository.updateStatus("TR1", TrialStates.COMPLETED, TrialStates.REFUNDED)).thenReturn(1);
        when(settlementPort.requestTrialRefund("TR1", 10000L, "COMPLETED"))
                .thenReturn(new SettlementPort.RefundTicket("RF1", 10000L, "PROCESSING"));

        RefundView view = service.refundTrial("TR1", 777L);

        assertThat(view.refundNo()).isEqualTo("RF1");
        assertThat(view.amount()).isEqualTo(10000L);
        assertThat(view.status()).isEqualTo("PROCESSING");
        assertThat(view.expectedArrivalDays()).isEqualTo(3);
    }

    @Test
    void refundTrialUsesStoredRefundRatioForNoShowGuardian() {
        TrialLesson trial = new TrialLesson(null, "TR1", 101L, 201L, null, START, END, "ONLINE",
                10000L, TrialStates.NO_SHOW_GUARDIAN, true, "GUARDIAN", START, 5000, null);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));
        when(trialLessonRepository.updateStatus("TR1", TrialStates.NO_SHOW_GUARDIAN, TrialStates.REFUNDED)).thenReturn(1);
        when(settlementPort.requestTrialRefund("TR1", 5000L, "NO_SHOW_GUARDIAN"))
                .thenReturn(new SettlementPort.RefundTicket("RF2", 5000L, "PROCESSING"));

        RefundView view = service.refundTrial("TR1", 777L);
        assertThat(view.amount()).as("半额退：10000 × 5000 / 10000").isEqualTo(5000L);
    }

    @Test
    void refundTrialRejectsBookedTrial() {
        TrialLesson trial = trial("TR1", 101L, 201L, TrialStates.BOOKED);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));
        assertThatThrownBy(() -> service.refundTrial("TR1", 777L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        verify(settlementPort, never()).requestTrialRefund(anyString(), anyLong(), anyString());
    }

    @Test
    void refundTrialReplaysFirstTicketWhenAlreadyRefunded() {
        TrialLesson trial = new TrialLesson(null, "TR1", 101L, 201L, null, START, END, "ONLINE",
                10000L, TrialStates.REFUNDED, true, null, null, 10000, null);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));
        when(settlementPort.requestTrialRefund("TR1", 10000L, "REFUNDED"))
                .thenReturn(new SettlementPort.RefundTicket("RF1", 10000L, "PROCESSING"));

        RefundView view = service.refundTrial("TR1", 777L);

        assertThat(view.refundNo()).as("T049：重复申请重放首次回执").isEqualTo("RF1");
        verify(trialLessonRepository, never()).updateStatus(anyString(), any(), any());
    }

    @Test
    void refundTrialReturnsTicketWhenConcurrentAdvanceWins() {
        TrialLesson trial = new TrialLesson(null, "TR1", 101L, 201L, null, START, END, "ONLINE",
                10000L, TrialStates.COMPLETED, true, null, null, null, null);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));
        when(trialLessonRepository.updateStatus("TR1", TrialStates.COMPLETED, TrialStates.REFUNDED)).thenReturn(0);
        when(settlementPort.requestTrialRefund("TR1", 10000L, "COMPLETED"))
                .thenReturn(new SettlementPort.RefundTicket("RF9", 10000L, "PROCESSING"));

        RefundView view = service.refundTrial("TR1", 777L);

        assertThat(view.refundNo()).as("并发推进 0 行时仍幂等返回回执").isEqualTo("RF9");
    }

    @Test
    void refundTrialForbiddenForOtherGuardian() {
        TrialLesson trial = trial("TR1", 101L, 201L, TrialStates.COMPLETED);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));
        assertThatThrownBy(() -> service.refundTrial("TR1", 888L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void getTrialExposesNoShowVisibilityForT109() {
        TrialLesson trial = new TrialLesson(null, "TR1", 101L, 201L, null, START, END, "ONLINE",
                10000L, TrialStates.NO_SHOW_TEACHER, true, "TEACHER", START, 10000, null);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));

        TrialView view = service.getTrial("TR1", 777L);
        assertThat(view.noShowParty()).isEqualTo("TEACHER");
        assertThat(view.noShowAt()).isEqualTo(START);
        assertThat(view.refundRatioBps()).isEqualTo(10000);
    }

    @Test
    void getTrialForbiddenForOtherGuardian() {
        TrialLesson trial = trial("TR1", 101L, 201L, TrialStates.BOOKED);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial));
        assertThatThrownBy(() -> service.getTrial("TR1", 888L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    // ---------------------------------------------------------------- fixtures & helpers

    private void stubHappyPath() {
        when(demandRepository.findByDemandNoLatest("D1")).thenReturn(Optional.of(demand()));
        when(studentRepository.findById(101L)).thenReturn(Optional.of(student()));
        when(teacherRepository.findByTeacherNo("T1")).thenReturn(Optional.of(teacher(Teacher.VerifyStatus.APPROVED, "ACTIVE")));
        when(teacherRepository.findIdByTeacherNo("T1")).thenReturn(Optional.of(201L));
        when(trialLessonRepository.listByTeacherAndTimeRange(anyLong(), any(Instant.class), any(Instant.class)))
                .thenReturn(List.of());
        when(trialLessonRepository.listByStudentAndTimeRange(anyLong(), any(Instant.class), any(Instant.class)))
                .thenReturn(List.of());
    }

    /**
     * 与真实 IdempotencyEngine 语义一致的仿真：同键首次执行 action 并缓存结果，
     * 同键同参重放缓存结果（不执行 action），同键异参抛 IdempotencyConflictException。
     */
    private void stubIdempotencyEngine() {
        Map<String, String> hashes = new HashMap<>();
        Map<String, Object> results = new HashMap<>();
        try {
            when(idempotencyEngine.execute(anyString(), anyString(), anyString(), any(), any()))
                    .thenAnswer(invocation -> {
                        String idemKey = invocation.getArgument(0);
                        String requestHash = invocation.getArgument(2);
                        String previous = hashes.putIfAbsent(idemKey, requestHash);
                        if (previous != null && !previous.equals(requestHash)) {
                            throw new com.dianshi.common.error.IdempotencyConflictException(idemKey);
                        }
                        if (results.containsKey(idemKey)) {
                            return results.get(idemKey);
                        }
                        IdempotencyEngine.Action<Object> action = invocation.getArgument(4);
                        Object result = action.run();
                        results.put(idemKey, result);
                        return result;
                    });
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    private static DemandProfile demand() {
        return new DemandProfile(null, "D1", 101L, 1, List.of("MATH_K12"), List.of("内向"), "巩固数学",
                10000L, 20000L, List.of(Map.of("dayOfWeek", 1)), "ONLINE", null, true, "ACTIVE", Instant.now());
    }

    private static StudentProfile student() {
        return new StudentProfile(101L, "ST1", 777L, "PS-ST1", "小明", "PRIMARY", null,
                true, "GC1", "ACTIVE", Instant.now());
    }

    private static Teacher teacher(Teacher.VerifyStatus verifyStatus, String status) {
        return new Teacher("T1", 555L, "编程猫老师", "PERSON-REF-555", List.of("MATH_K12"), "JUNIOR",
                List.of("耐心"), 5, verifyStatus, null, null, 15000L, true, null, null, null,
                700, "T1", List.of(), status, 0);
    }

    private static TrialLesson trial(String trialNo, long studentId, long teacherId, TrialStates status) {
        return new TrialLesson(null, trialNo, studentId, teacherId, null,
                START, END, "ONLINE", 10000L, status, true, null, null, null, null);
    }
}
