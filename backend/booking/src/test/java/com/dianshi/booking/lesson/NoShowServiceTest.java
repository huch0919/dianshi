package com.dianshi.booking.lesson;

import java.time.Instant;
import java.util.Optional;

import com.dianshi.booking.app.TrialService;
import com.dianshi.booking.domain.NoShowParty;
import com.dianshi.booking.domain.TrialLesson;
import com.dianshi.booking.domain.TrialLessonRepository;
import com.dianshi.booking.statemachine.TrialStates;
import com.dianshi.common.error.IllegalStateTransitionException;
import com.dianshi.settlement.port.SettlementPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T109：爽约判定与退款比例验收——TEACHER/PLATFORM 全退 10000、GUARDIAN 半退 5000、
 * refund_ratio 落库值正确（经 markNoShow 参数）、trial 状态推进正确（BOOKED/STARTED 之外拒绝）。
 */
class NoShowServiceTest {

    private static final Instant START = Instant.parse("2026-12-02T10:00:00Z");
    private static final Instant JUDGED_AT = Instant.parse("2026-12-02T10:05:00Z");

    private TrialLessonRepository trialLessonRepository;
    private SettlementPort settlementPort;
    private TrialService trialService;
    private NoShowService service;

    @BeforeEach
    void setUp() {
        trialLessonRepository = mock(TrialLessonRepository.class);
        settlementPort = mock(SettlementPort.class);
        trialService = mock(TrialService.class);
        service = new NoShowService(trialLessonRepository, settlementPort, trialService);
    }

    @Test
    void teacherNoShowRefundsFully() {
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial(TrialStates.BOOKED)));

        service.judgeTeacherNoShow("TR1", JUDGED_AT);

        verify(trialLessonRepository).markNoShow("TR1", NoShowParty.TEACHER, JUDGED_AT, 10000);
        verify(settlementPort).requestTrialRefund("TR1", 10000L, "NO_SHOW_TEACHER");
    }

    @Test
    void guardianNoShowRefundsHalf() {
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial(TrialStates.STARTED)));

        service.judgeGuardianNoShow("TR1", JUDGED_AT);

        verify(trialLessonRepository).markNoShow("TR1", NoShowParty.GUARDIAN, JUDGED_AT, 5000);
        verify(settlementPort).requestTrialRefund("TR1", 5000L, "NO_SHOW_GUARDIAN");
    }

    @Test
    void refundRatioByParty() {
        assertThat(NoShowParty.TEACHER.refundRatioBps()).as("TEACHER→10000 全退").isEqualTo(10000);
        assertThat(NoShowParty.PLATFORM.refundRatioBps()).as("PLATFORM→10000 全退").isEqualTo(10000);
        assertThat(NoShowParty.GUARDIAN.refundRatioBps()).as("GUARDIAN→5000 半退").isEqualTo(5000);
        assertThat(NoShowParty.NONE.refundRatioBps()).as("NONE→0 不退").isZero();
    }

    @Test
    void noShowTrialPriceBasedRefundAmountIsExact() {
        // 奇数价 9999 半退向下取整：9999 × 5000 / 10000 = 4999.5 → 4999
        TrialLesson odd = new TrialLesson(null, "TR1", 101L, 201L, null, START, START.plusSeconds(3600),
                "ONLINE", 9999L, TrialStates.BOOKED, true, null, null, null, null);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(odd));

        service.judgeGuardianNoShow("TR1", JUDGED_AT);

        verify(settlementPort).requestTrialRefund("TR1", 4999L, "NO_SHOW_GUARDIAN");
    }

    @Test
    void illegalTrialStatePropagatesAndSkipsRefund() {
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(trial(TrialStates.COMPLETED)));
        doThrow(new IllegalStateTransitionException(TrialStates.COMPLETED, TrialStates.NO_SHOW_TEACHER))
                .when(trialLessonRepository).markNoShow(anyString(), any(), any(Instant.class), anyInt());

        assertThatThrownBy(() -> service.judgeTeacherNoShow("TR1", JUDGED_AT))
                .as("COMPLETED 不在 BOOKED/STARTED → NO_SHOW_* 白名单，状态推进被守卫拒绝")
                .isInstanceOf(IllegalStateTransitionException.class);
        verify(settlementPort, never()).requestTrialRefund(anyString(), any(long.class), anyString());
    }

    @Test
    void missingTrialNotFound() {
        when(trialLessonRepository.findByTrialNo("TR-UNKNOWN")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.judgeTeacherNoShow("TR-UNKNOWN", JUDGED_AT))
                .isInstanceOf(com.dianshi.common.error.BusinessException.class);
    }

    @Test
    void cancelByGuardianDelegatesToTrialService() {
        service.cancelByGuardian("TR1", JUDGED_AT);
        verify(trialService).cancelByGuardian("TR1", JUDGED_AT);
    }

    private static TrialLesson trial(TrialStates status) {
        return new TrialLesson(null, "TR1", 101L, 201L, null, START, START.plusSeconds(3600),
                "ONLINE", 10000L, status, true, null, null, null, null);
    }
}
