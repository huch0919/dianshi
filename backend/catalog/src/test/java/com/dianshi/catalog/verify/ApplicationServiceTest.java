package com.dianshi.catalog.verify;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.catalog.domain.ApplicationRecord;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * T015：入驻提交幂等验收。
 */
class ApplicationServiceTest {

    private static final long ACCOUNT_ID = 1001L;
    private static final ApplicationSubmitCommand CMD = new ApplicationSubmitCommand(
            "PERSON-REF-1001",
            List.of(Map.of("type", "TEACHER_QUALIFICATION", "certNo", "C-001", "expireAt", "2027-06-30")),
            "本科/计算机科学与技术",
            5);

    private TeacherRepository teacherRepository;
    private IdempotencyEngine idempotencyEngine;
    private ApplicationService service;

    @BeforeEach
    void setUp() {
        teacherRepository = mock(TeacherRepository.class);
        idempotencyEngine = mock(IdempotencyEngine.class);
        service = new ApplicationService(teacherRepository, idempotencyEngine, new ObjectMapper());
    }

    @Test
    void existingPendingApplicationIsReturnedWithoutDuplicating() throws Throwable {
        stubEngineToRunAction();
        when(teacherRepository.findLatestApplicationByAccountId(ACCOUNT_ID))
                .thenReturn(Optional.of(pendingApplication()));

        ApplicationView view = service.submit(ACCOUNT_ID, CMD);

        assertThat(view.applicationNo()).isEqualTo("AP-PENDING-1");
        assertThat(view.status()).isEqualTo("PENDING");
        verify(teacherRepository, never()).insertApplication(any());
        verify(teacherRepository, never()).insert(any(Teacher.class));
        verify(teacherRepository).findLatestApplicationByAccountId(ACCOUNT_ID);
    }

    @Test
    void newAccountCreatesApplicationAndTeacherRow() throws Throwable {
        stubEngineToRunAction();
        when(teacherRepository.findLatestApplicationByAccountId(ACCOUNT_ID)).thenReturn(Optional.empty());
        when(teacherRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.empty());

        ApplicationView view = service.submit(ACCOUNT_ID, CMD);

        ArgumentCaptor<ApplicationRecord> applicationCaptor = ArgumentCaptor.forClass(ApplicationRecord.class);
        verify(teacherRepository).insertApplication(applicationCaptor.capture());
        ApplicationRecord saved = applicationCaptor.getValue();
        assertThat(saved.applicationNo()).startsWith("AP");
        assertThat(saved.accountId()).isEqualTo(ACCOUNT_ID);
        assertThat(saved.status()).isEqualTo("PENDING");
        assertThat(saved.teacherNo()).startsWith("T");
        assertThat(saved.certificates()).isEqualTo(CMD.certificates());
        assertThat(view.applicationNo()).isEqualTo(saved.applicationNo());
        assertThat(view.status()).isEqualTo("PENDING");

        ArgumentCaptor<Teacher> teacherCaptor = ArgumentCaptor.forClass(Teacher.class);
        verify(teacherRepository).insert(teacherCaptor.capture());
        Teacher teacher = teacherCaptor.getValue();
        assertThat(teacher.teacherNo()).isEqualTo(saved.teacherNo());
        assertThat(teacher.accountId()).isEqualTo(ACCOUNT_ID);
        assertThat(teacher.verifyStatus()).isEqualTo(Teacher.VerifyStatus.PENDING);
        assertThat(teacher.realNameRef()).isEqualTo("PERSON-REF-1001");
        assertThat(teacher.pricePerLesson()).isZero();
        assertThat(teacher.teachYears()).isEqualTo(5);
        assertThat(teacher.displayName()).isNotBlank();
    }

    @Test
    void rejectedTeacherResubmissionAdvancesTeacherBackToPending() throws Throwable {
        stubEngineToRunAction();
        when(teacherRepository.findLatestApplicationByAccountId(ACCOUNT_ID)).thenReturn(Optional.empty());
        Teacher rejected = teacherWithStatus(Teacher.VerifyStatus.REJECTED);
        when(teacherRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(rejected));

        service.submit(ACCOUNT_ID, CMD);

        verify(teacherRepository).updateVerifyStatus("T1",
                Teacher.VerifyStatus.REJECTED, Teacher.VerifyStatus.PENDING, null, null);
        verify(teacherRepository, never()).insert(any(Teacher.class));
        verify(teacherRepository).insertApplication(any(ApplicationRecord.class));
    }

    @Test
    void approvedTeacherCannotResubmit() throws Throwable {
        stubEngineToRunAction();
        when(teacherRepository.findLatestApplicationByAccountId(ACCOUNT_ID)).thenReturn(Optional.empty());
        when(teacherRepository.findByAccountId(ACCOUNT_ID))
                .thenReturn(Optional.of(teacherWithStatus(Teacher.VerifyStatus.APPROVED)));

        assertThatThrownBy(() -> service.submit(ACCOUNT_ID, CMD))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        verify(teacherRepository, never()).insertApplication(any());
        verify(teacherRepository, never()).updateVerifyStatus(any(), any(), any(), any(), any());
    }

    @Test
    void replayedEngineResultIsPassedThroughWithoutTouchingRepository() throws Throwable {
        ApplicationView replayed = new ApplicationView("AP-FIRST", "PENDING", null,
                Instant.parse("2026-11-30T10:00:00Z"), "本科", 5);
        when(idempotencyEngine.execute(anyString(), anyString(), anyString(), eq(ApplicationView.class), any()))
                .thenReturn(replayed);

        ApplicationView result = service.submit(ACCOUNT_ID, CMD);

        assertThat(result).isSameAs(replayed);
        verifyNoInteractions(teacherRepository);
    }

    @Test
    void invalidCommandIsRejectedBeforeIdempotency() {
        ApplicationSubmitCommand blankRef = new ApplicationSubmitCommand(" ", CMD.certificates(), "本科", 5);

        assertThatThrownBy(() -> service.submit(ACCOUNT_ID, blankRef))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        assertThatThrownBy(() -> service.submit(ACCOUNT_ID, new ApplicationSubmitCommand("REF", List.of(), null, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        verifyNoInteractions(idempotencyEngine);
        verifyNoInteractions(teacherRepository);
    }

    // ---------------------------------------------------------------- helpers

    /** 让 mock 的幂等引擎真实执行业务 action（模拟「首次调用」路径）。 */
    @SuppressWarnings("unchecked")
    private void stubEngineToRunAction() throws Throwable {
        when(idempotencyEngine.execute(anyString(), anyString(), anyString(), eq(ApplicationView.class), any()))
                .thenAnswer(invocation -> ((IdempotencyEngine.Action<ApplicationView>) invocation.getArgument(4)).run());
    }

    private static ApplicationRecord pendingApplication() {
        return new ApplicationRecord("AP-PENDING-1", ACCOUNT_ID, "T1", "本科", 5, CMD.certificates(),
                "PERSON-REF-1001", "PENDING", null, Instant.parse("2026-11-30T10:00:00Z"), null, null);
    }

    private static Teacher teacherWithStatus(Teacher.VerifyStatus status) {
        return new Teacher("T1", ACCOUNT_ID, "已存在老师", "PERSON-REF-1001",
                List.of(), "PRIMARY", List.of(), 5, status, null, null, 8000L,
                false, null, null, null, 600, "T1", List.of(), "ACTIVE", 0);
    }
}
