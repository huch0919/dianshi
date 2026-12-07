package com.dianshi.catalog.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.catalog.credential.CredentialRecord;
import com.dianshi.catalog.credential.CredentialRepository;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.export.ExportSlice;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T103 验收：仅返回本教师数据；不含订单与评价等跨域字段。
 */
class TeacherExportControllerTest {

    private static final String TOKEN = "test-internal-token";

    @Test
    @DisplayName("返回本教师档案与资质，字段不含订单/评价")
    void exportsTeacherOwnDataOnly() {
        Fixture f = new Fixture();
        when(f.teacherRepository.findByTeacherNo("T001")).thenReturn(Optional.of(teacher("T001")));
        when(f.credentialRepository.listByTeacherNo("T001")).thenReturn(List.of(
                new CredentialRecord("C001", "T001", "TEACHER_QUALIFICATION", "CERT-1",
                        LocalDate.parse("2020-01-01"), LocalDate.parse("2030-01-01"),
                        "MANUAL", Instant.parse("2026-01-01T00:00:00Z"), "uploads/T001/C001.pdf", "VERIFIED")));

        ExportSlice slice = f.controller.exportTeacher("T001", "TEACHER", TOKEN);

        assertThat(slice.domain()).isEqualTo("catalog");
        assertThat(slice.subjectNo()).isEqualTo("T001");
        assertThat(slice.rowCount()).isEqualTo(2);
        Map<String, Object> profile = slice.rows().get(0);
        assertThat(profile).containsEntry("recordType", "TEACHER_PROFILE")
                .containsEntry("teacherNo", "T001")
                .containsEntry("pricePerLesson", 15000L)
                .containsEntry("feeTier", "T2");
        Map<String, Object> credential = slice.rows().get(1);
        assertThat(credential).containsEntry("recordType", "CREDENTIAL")
                .containsEntry("credentialNo", "C001");

        // 跨域字段扫描：订单、评价、结算均不得出现
        assertThat(slice.rows())
                .allSatisfy(row -> assertThat(row.keySet())
                        .noneMatch(key -> key.toLowerCase().contains("order")
                                || key.toLowerCase().contains("review")
                                || key.toLowerCase().contains("settle")
                                || key.toLowerCase().contains("amount")));
    }

    @Test
    @DisplayName("教师不存在：404")
    void unknownTeacherNotFound() {
        Fixture f = new Fixture();
        when(f.teacherRepository.findByTeacherNo("T404")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> f.controller.exportTeacher("T404", "TEACHER", TOKEN))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("非教师主体：返回空切片")
    void nonTeacherSubjectEmpty() {
        Fixture f = new Fixture();

        assertThat(f.controller.exportTeacher("S001", "STUDENT", TOKEN).rowCount()).isZero();
    }

    private static Teacher teacher(String teacherNo) {
        return new Teacher(teacherNo, 100L, "王老师", "PT-1", List.of("MATH"), "JUNIOR",
                List.of("STRICT"), 8, Teacher.VerifyStatus.APPROVED,
                Instant.parse("2026-01-01T00:00:00Z"), LocalDate.parse("2030-01-01"),
                15000L, true, 5000, 39.9, 116.4, 720, "T2",
                List.of(Map.of("dayOfWeek", 6, "startTime", "09:00", "endTime", "11:00")),
                "ACTIVE", 0L);
    }

    /** 测试夹具。 */
    private static final class Fixture {
        final TeacherRepository teacherRepository = mock(TeacherRepository.class);
        final CredentialRepository credentialRepository = mock(CredentialRepository.class);
        final TeacherExportController controller = new TeacherExportController(
                teacherRepository, credentialRepository, TOKEN);
    }
}
