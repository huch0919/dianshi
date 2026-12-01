package com.dianshi.catalog.profile;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T022：档案编辑验收——PENDING/资质过期教师改价 CONFLICT，APPROVED 教师更新成功且回读新价。
 */
class ProfileUpdateServiceTest {

    private static final long ACCOUNT_ID = 1001L;
    private static final String TEACHER_NO = "T202612010001";
    private static final LocalDate TODAY = LocalDate.now();

    private TeacherRepository teacherRepository;
    private ProfileUpdateService service;

    @BeforeEach
    void setUp() {
        teacherRepository = mock(TeacherRepository.class);
        service = new ProfileUpdateService(teacherRepository);
    }

    @Test
    void pendingTeacherCannotUpdateProfile() {
        when(teacherRepository.findByAccountId(ACCOUNT_ID))
                .thenReturn(Optional.of(teacher(Teacher.VerifyStatus.PENDING, TODAY.plusYears(1), 10000L)));

        assertThatThrownBy(() -> service.update(ACCOUNT_ID, command(20000L)))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("审核未通过或资质已过期");
        verify(teacherRepository, never()).updateProfile(any(), any(), any(), anyLong(), anyBoolean(), any(), any(), any(), anyLong());
    }

    @Test
    void expiredTeacherCannotUpdateProfile() {
        when(teacherRepository.findByAccountId(ACCOUNT_ID))
                .thenReturn(Optional.of(teacher(Teacher.VerifyStatus.APPROVED, TODAY.minusDays(1), 10000L)));

        assertThatThrownBy(() -> service.update(ACCOUNT_ID, command(20000L)))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("审核未通过或资质已过期");
        verify(teacherRepository, never()).updateProfile(any(), any(), any(), anyLong(), anyBoolean(), any(), any(), any(), anyLong());
    }

    @Test
    void approvedTeacherUpdatesProfileAndReadsBackNewPrice() {
        Teacher approved = teacher(Teacher.VerifyStatus.APPROVED, TODAY.plusYears(1), 10000L);
        when(teacherRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(approved));
        when(teacherRepository.updateProfile(eq(TEACHER_NO), eq(List.of("严谨")),
                eq(List.of(Map.of("dayOfWeek", 1, "startTime", "09:00", "endTime", "11:00"))),
                eq(20000L), eq(true), eq(8000), eq(31.2304), eq(121.4737), eq(0L)))
                .thenReturn(1);
        Teacher updated = new Teacher(TEACHER_NO, ACCOUNT_ID, "待审老师", "PERSON-REF-1001",
                List.of("MATH_K12"), "JUNIOR", List.of("严谨"), 5, Teacher.VerifyStatus.APPROVED,
                Instant.parse("2026-01-01T00:00:00Z"), TODAY.plusYears(1), 20000L, true, 8000,
                31.2304, 121.4737, 600, "T1", List.of(), "ACTIVE", 0);
        when(teacherRepository.findByTeacherNo(TEACHER_NO)).thenReturn(Optional.of(updated));

        TeacherProfileView view = service.update(ACCOUNT_ID,
                new ProfileUpdateCommand(List.of("严谨"),
                        List.of(Map.of("dayOfWeek", 1, "startTime", "09:00", "endTime", "11:00")),
                        20000L, true, 8000));

        assertThat(view.unitPrice()).isEqualTo(20000L);
        assertThat(view.teacherNo()).isEqualTo(TEACHER_NO);
        assertThat(view.verifyStatus()).isEqualTo("APPROVED");
        assertThat(view.styleTags()).containsExactly("严谨");
        assertThat(view.exposureQuota()).isZero();
        assertThat(view.onlineEnabled()).isTrue();
        assertThat(view.radiusMeters()).isEqualTo(8000);
    }

    @Test
    void concurrentProfileModificationConflicts() {
        Teacher approved = teacher(Teacher.VerifyStatus.APPROVED, TODAY.plusYears(1), 10000L);
        when(teacherRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(approved));
        when(teacherRepository.updateProfile(any(), any(), any(), anyLong(), anyBoolean(), any(), any(), any(), anyLong()))
                .thenReturn(0);

        assertThatThrownBy(() -> service.update(ACCOUNT_ID, command(20000L)))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        verify(teacherRepository, never()).findByTeacherNo(any());
    }

    @Test
    void negativePriceIsBadRequest() {
        when(teacherRepository.findByAccountId(ACCOUNT_ID))
                .thenReturn(Optional.of(teacher(Teacher.VerifyStatus.APPROVED, TODAY.plusYears(1), 10000L)));

        assertThatThrownBy(() -> service.update(ACCOUNT_ID, command(-1L)))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        verify(teacherRepository, never()).updateProfile(any(), any(), any(), anyLong(), anyBoolean(), any(), any(), any(), anyLong());
    }

    @Test
    void getReturnsProfileViewOfOwnAccount() {
        when(teacherRepository.findByAccountId(ACCOUNT_ID))
                .thenReturn(Optional.of(teacher(Teacher.VerifyStatus.APPROVED, TODAY.plusYears(1), 15000L)));

        TeacherProfileView view = service.get(ACCOUNT_ID);

        ArgumentCaptor<Long> accountIdCaptor = ArgumentCaptor.forClass(Long.class);
        verify(teacherRepository).findByAccountId(accountIdCaptor.capture());
        assertThat(accountIdCaptor.getValue()).isEqualTo(ACCOUNT_ID);
        assertThat(view.unitPrice()).isEqualTo(15000L);
        assertThat(view.displayName()).isEqualTo("待审老师");
        assertThat(view.creditScore()).isEqualTo(600);
        assertThat(view.feeTier()).isEqualTo("T1");
        assertThat(view.status()).isEqualTo("ACTIVE");
    }

    @Test
    void unknownTeacherIsNotFound() {
        when(teacherRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(ACCOUNT_ID))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    // ---------------------------------------------------------------- fixtures

    private static ProfileUpdateCommand command(long unitPrice) {
        return new ProfileUpdateCommand(List.of("严谨"), List.of(), unitPrice, true, null);
    }

    private static Teacher teacher(Teacher.VerifyStatus verifyStatus, LocalDate certExpireAt, long unitPrice) {
        return new Teacher(TEACHER_NO, ACCOUNT_ID, "待审老师", "PERSON-REF-1001",
                List.of("MATH_K12"), "JUNIOR", List.of("耐心"), 5, verifyStatus,
                Instant.parse("2026-01-01T00:00:00Z"), certExpireAt, unitPrice,
                false, 3000, 31.2304, 121.4737, 600, "T1", List.of(), "ACTIVE", 0);
    }
}
