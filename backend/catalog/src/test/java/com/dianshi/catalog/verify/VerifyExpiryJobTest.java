package com.dianshi.catalog.verify;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.catalog.search.TeacherIndexPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T014：到期扫描验收——APPROVED→EXPIRED 推进 + ES 摘除 + 返回过期数量。
 */
class VerifyExpiryJobTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 1);

    private TeacherRepository teacherRepository;
    private TeacherIndexPort teacherIndexPort;
    private VerifyExpiryJob job;

    @BeforeEach
    void setUp() {
        teacherRepository = mock(TeacherRepository.class);
        teacherIndexPort = mock(TeacherIndexPort.class);
        job = new VerifyExpiryJob(teacherRepository, teacherIndexPort, true);
    }

    @Test
    void expireOverdueAdvancesEachTeacherToExpiredAndRemovesFromIndex() {
        Instant verifyAt = Instant.parse("2026-01-10T00:00:00Z");
        LocalDate certExpireAt = TODAY.minusDays(1);
        Teacher first = approvedTeacher("T1", 1001L, verifyAt, certExpireAt);
        Teacher second = approvedTeacher("T2", 1002L, verifyAt, certExpireAt);
        when(teacherRepository.listExpiredBefore(TODAY)).thenReturn(List.of(first, second));
        when(teacherRepository.updateVerifyStatus(any(), any(), any(), any(), any())).thenReturn(1);

        int count = job.expireOverdue(TODAY);

        assertThat(count).isEqualTo(2);
        verify(teacherRepository).updateVerifyStatus("T1",
                Teacher.VerifyStatus.APPROVED, Teacher.VerifyStatus.EXPIRED, verifyAt, certExpireAt);
        verify(teacherRepository).updateVerifyStatus("T2",
                Teacher.VerifyStatus.APPROVED, Teacher.VerifyStatus.EXPIRED, verifyAt, certExpireAt);
        verify(teacherIndexPort).removeTeacher("T1");
        verify(teacherIndexPort).removeTeacher("T2");
    }

    @Test
    void concurrentlyAdvancedTeacherIsSkippedFromIndexRemoval() {
        Teacher teacher = approvedTeacher("T3", 1003L, Instant.now(), TODAY.minusDays(3));
        when(teacherRepository.listExpiredBefore(TODAY)).thenReturn(List.of(teacher));
        when(teacherRepository.updateVerifyStatus("T3",
                Teacher.VerifyStatus.APPROVED, Teacher.VerifyStatus.EXPIRED, teacher.verifyAt(), teacher.certExpireAt()))
                .thenReturn(0);

        int count = job.expireOverdue(TODAY);

        assertThat(count).isEqualTo(1);
        verify(teacherIndexPort, never()).removeTeacher(any());
    }

    private static Teacher approvedTeacher(String teacherNo, long accountId, Instant verifyAt, LocalDate certExpireAt) {
        return new Teacher(teacherNo, accountId, "到期老师" + accountId, "PERSON-REF-" + accountId,
                List.of("MATH_K12"), "JUNIOR", List.of("严谨"), 8, Teacher.VerifyStatus.APPROVED,
                verifyAt, certExpireAt, 18000L, true, 3000, null, null, 680, "T1",
                List.of(), "ACTIVE", 0);
    }
}
