package com.dianshi.catalog.verify;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.catalog.domain.ApplicationRecord;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.catalog.search.TeacherIndexPort;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.error.IllegalStateTransitionException;
import com.dianshi.common.mq.OutboxPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * T016：资质审核（approve/reject）验收——状态机推进、审计结果、ES 同步与并发保护。
 */
class VerifyReviewServiceTest {

    private static final String APPLICATION_NO = "AP202612010001";
    private static final String TEACHER_NO = "T202612010001";
    private static final long ACCOUNT_ID = 1001L;
    private static final long OPERATOR = 999L;
    private static final Instant SUBMITTED_AT = Instant.parse("2026-11-30T10:00:00Z");

    private TeacherRepository teacherRepository;
    private TeacherIndexPort teacherIndexPort;
    private OutboxPublisher outboxPublisher;
    private VerifyReviewService service;

    @BeforeEach
    void setUp() {
        teacherRepository = mock(TeacherRepository.class);
        teacherIndexPort = mock(TeacherIndexPort.class);
        outboxPublisher = mock(OutboxPublisher.class);
        service = new VerifyReviewService(teacherRepository, teacherIndexPort, outboxPublisher);
    }

    @Test
    void approveAdvancesTeacherAndApplicationAndIndexesTeacher() {
        LocalDate earliestExpire = LocalDate.of(2026, 12, 31);
        when(teacherRepository.findApplicationByNo(APPLICATION_NO))
                .thenReturn(Optional.of(application("PENDING", certificates("2027-06-30", "2026-12-31"))));
        when(teacherRepository.findByTeacherNo(TEACHER_NO))
                .thenReturn(Optional.of(teacher(Teacher.VerifyStatus.PENDING)));
        when(teacherRepository.updateVerifyStatus(eq(TEACHER_NO), eq(Teacher.VerifyStatus.PENDING),
                eq(Teacher.VerifyStatus.APPROVED), any(), eq(earliestExpire))).thenReturn(1);

        var outcome = service.approve(APPLICATION_NO, OPERATOR);

        verify(teacherRepository).updateApplicationStatus(eq(APPLICATION_NO), eq("APPROVED"),
                isNull(), any(Instant.class), eq(OPERATOR));
        ArgumentCaptor<Teacher> indexed = ArgumentCaptor.forClass(Teacher.class);
        verify(teacherIndexPort).indexTeacher(indexed.capture());
        assertThat(indexed.getValue().teacherNo()).isEqualTo(TEACHER_NO);

        assertThat(outcome.targetNo()).isEqualTo(APPLICATION_NO);
        assertThat(outcome.before()).isEqualTo("PENDING");
        assertThat(outcome.after()).isEqualTo("APPROVED");
        assertThat(outcome.data().applicationNo()).isEqualTo(APPLICATION_NO);
        assertThat(outcome.data().status()).isEqualTo("APPROVED");

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(outboxPublisher).publish(eq("VERIFY_RESULT"), eq(APPLICATION_NO), payloadCaptor.capture());
        Map<String, Object> published = (Map<String, Object>) payloadCaptor.getValue();
        assertThat(published.get("eventType")).isEqualTo("VERIFY_RESULT");
        assertThat(published.get("teacherAccountId")).isEqualTo(ACCOUNT_ID);
        assertThat(published.get("applicationNo")).isEqualTo(APPLICATION_NO);
        assertThat(published.get("result")).isEqualTo("APPROVED");
        assertThat(published).as("审核通过不携带驳回原因").doesNotContainKey("reason");
    }

    @Test
    void rejectWritesNonEmptyReasonsAndRemovesTeacherFromIndex() {
        when(teacherRepository.findApplicationByNo(APPLICATION_NO))
                .thenReturn(Optional.of(application("PENDING", certificates("2027-06-30"))));
        when(teacherRepository.findByTeacherNo(TEACHER_NO))
                .thenReturn(Optional.of(teacher(Teacher.VerifyStatus.PENDING)));
        when(teacherRepository.updateVerifyStatus(eq(TEACHER_NO), eq(Teacher.VerifyStatus.PENDING),
                eq(Teacher.VerifyStatus.REJECTED), isNull(), isNull())).thenReturn(1);

        var outcome = service.reject(APPLICATION_NO, List.of("资质材料不清晰", " ", "教龄证明缺失"), OPERATOR);

        verify(teacherRepository).updateApplicationStatus(eq(APPLICATION_NO), eq("REJECTED"), anyList(),
                any(Instant.class), eq(OPERATOR));
        ArgumentCaptor<List<String>> reasonsCaptor = ArgumentCaptor.forClass(List.class);
        verify(teacherRepository).updateApplicationStatus(eq(APPLICATION_NO), eq("REJECTED"),
                reasonsCaptor.capture(), any(Instant.class), eq(OPERATOR));
        assertThat(reasonsCaptor.getValue()).containsExactly("资质材料不清晰", "教龄证明缺失");
        verify(teacherIndexPort).removeTeacher(TEACHER_NO);

        assertThat(outcome.after()).isEqualTo("REJECTED");
        assertThat(outcome.reason()).contains("资质材料不清晰").contains("教龄证明缺失");
        assertThat(outcome.data().rejectReasons()).isNotEmpty();
        assertThat(outcome.data().rejectReasons()).containsExactly("资质材料不清晰", "教龄证明缺失");

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(outboxPublisher).publish(eq("VERIFY_RESULT"), eq(APPLICATION_NO), payloadCaptor.capture());
        Map<String, Object> published = (Map<String, Object>) payloadCaptor.getValue();
        assertThat(published.get("result")).isEqualTo("REJECTED");
        assertThat(published.get("reason")).isEqualTo("资质材料不清晰；教龄证明缺失");
    }

    @Test
    void approvingRejectedApplicationIsIllegalTransitionWithoutAnyWrite() {
        when(teacherRepository.findApplicationByNo(APPLICATION_NO))
                .thenReturn(Optional.of(application("REJECTED", certificates("2027-06-30"))));
        when(teacherRepository.findByTeacherNo(TEACHER_NO))
                .thenReturn(Optional.of(teacher(Teacher.VerifyStatus.REJECTED)));

        assertThatThrownBy(() -> service.approve(APPLICATION_NO, OPERATOR))
                .isInstanceOf(IllegalStateTransitionException.class);

        verify(teacherRepository, never()).updateVerifyStatus(any(), any(), any(), any(), any());
        verify(teacherRepository, never()).updateApplicationStatus(any(), any(), any(), any(), any());
        verifyNoInteractions(teacherIndexPort);
    }

    @Test
    void unknownApplicationIsNotFound() {
        when(teacherRepository.findApplicationByNo("AP-MISSING")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.approve("AP-MISSING", OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        verifyNoInteractions(teacherIndexPort);
    }

    @Test
    void rejectWithoutReasonsIsBadRequest() {
        assertThatThrownBy(() -> service.reject(APPLICATION_NO, List.of(" ", ""), OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        assertThatThrownBy(() -> service.reject(APPLICATION_NO, null, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        verify(teacherRepository, never()).updateApplicationStatus(any(), any(), any(), any(), any());
    }

    @Test
    void concurrentTeacherAdvancementConflictsBeforeApplicationWrite() {
        when(teacherRepository.findApplicationByNo(APPLICATION_NO))
                .thenReturn(Optional.of(application("PENDING", certificates("2027-06-30"))));
        when(teacherRepository.findByTeacherNo(TEACHER_NO))
                .thenReturn(Optional.of(teacher(Teacher.VerifyStatus.PENDING)));
        when(teacherRepository.updateVerifyStatus(eq(TEACHER_NO), eq(Teacher.VerifyStatus.PENDING),
                eq(Teacher.VerifyStatus.APPROVED), any(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.approve(APPLICATION_NO, OPERATOR))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        verify(teacherRepository, never()).updateApplicationStatus(any(), any(), any(), any(), any());
        verifyNoInteractions(teacherIndexPort);
    }

    // ---------------------------------------------------------------- fixtures

    private static ApplicationRecord application(String status, List<Map<String, Object>> certificates) {
        return new ApplicationRecord(APPLICATION_NO, ACCOUNT_ID, TEACHER_NO, "本科/计算机科学与技术", 5,
                certificates, "PERSON-REF-1001", status, null, SUBMITTED_AT, null, null);
    }

    private static List<Map<String, Object>> certificates(String... expireAts) {
        var builder = new java.util.ArrayList<Map<String, Object>>();
        for (int i = 0; i < expireAts.length; i++) {
            builder.add(Map.of("type", "TEACHER_QUALIFICATION", "certNo", "C-" + i, "expireAt", expireAts[i]));
        }
        return List.copyOf(builder);
    }

    private static Teacher teacher(Teacher.VerifyStatus verifyStatus) {
        return new Teacher(TEACHER_NO, ACCOUNT_ID, "待审老师", "PERSON-REF-1001",
                List.of(), "PRIMARY", List.of(), 5, verifyStatus, null, null, 8000L,
                false, null, null, null, 600, "T1", List.of(), "ACTIVE", 0);
    }
}
