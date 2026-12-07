package com.dianshi.demand.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.common.export.ExportSlice;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import com.dianshi.demand.privacy.MinorDataGuard;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T102 验收：未成年人切片返回 minorMasked=true 与 blockedFields；不返回其他监护人的档案。
 */
class ProfileExportControllerTest {

    private static final String TOKEN = "test-internal-token";

    @Test
    @DisplayName("未成年人：minorMasked=true 且列出被屏蔽字段")
    void minorSliceMasksSensitiveFields() {
        Fixture f = new Fixture();
        when(f.studentRepository.findByStudentNo("S001"))
                .thenReturn(Optional.of(student(10L, "S001", 900L, true)));
        when(f.demandRepository.findAllByStudentId(10L)).thenReturn(List.of(demand(10L, 1)));

        ExportSlice slice = f.controller.exportProfiles("S001", "STUDENT", TOKEN);

        assertThat(slice.minorMasked()).isTrue();
        assertThat(slice.blockedFields())
                .containsExactlyElementsOf(MinorDataGuard.MINOR_BLOCKED_FIELDS)
                .contains("realName", "preciseAddress", "idCardNo", "contactPhone", "tripTrace");
        assertThat(slice.rowCount()).isEqualTo(2);
        assertThat(slice.rows().get(0)).containsEntry("recordType", "STUDENT_PROFILE")
                .containsEntry("studentNo", "S001")
                .containsEntry("minorFlag", true)
                .doesNotContainKeys("guardianAccountId");
        assertThat(slice.rows().get(1)).containsEntry("recordType", "DEMAND")
                .containsEntry("demandNo", "D001")
                .containsEntry("version", 1);
    }

    @Test
    @DisplayName("成年学生：不裁剪，blockedFields 为空")
    void adultSliceNotMasked() {
        Fixture f = new Fixture();
        when(f.studentRepository.findByStudentNo("S002"))
                .thenReturn(Optional.of(student(11L, "S002", 901L, false)));
        when(f.demandRepository.findAllByStudentId(11L)).thenReturn(List.of());

        ExportSlice slice = f.controller.exportProfiles("S002", "STUDENT", TOKEN);

        assertThat(slice.minorMasked()).isFalse();
        assertThat(slice.blockedFields()).isEmpty();
        assertThat(slice.rowCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("仅返回该学生档案，不触碰其他监护人")
    void doesNotReturnOtherGuardiansProfiles() {
        Fixture f = new Fixture();
        when(f.studentRepository.findByStudentNo("S003"))
                .thenReturn(Optional.of(student(12L, "S003", 902L, false)));
        when(f.demandRepository.findAllByStudentId(12L)).thenReturn(List.of());

        ExportSlice slice = f.controller.exportProfiles("S003", "STUDENT", TOKEN);

        verify(f.studentRepository).findByStudentNo("S003");
        verify(f.studentRepository, never()).listByGuardianAccountId(902L);
        assertThat(slice.rows()).hasSize(1);
        assertThat(slice.rows().get(0)).containsEntry("studentNo", "S003");
    }

    private static StudentProfile student(long id, String studentNo, long guardianId, boolean minor) {
        return new StudentProfile(id, studentNo, guardianId, "PS-" + studentNo, "小点",
                minor ? "PRIMARY" : "ADULT", "2026", minor, minor ? "GC1" : null, "ACTIVE",
                Instant.parse("2026-12-01T00:00:00Z"));
    }

    private static DemandProfile demand(long studentId, int version) {
        return new DemandProfile(1L, "D001", studentId, version, List.of("MATH"), List.of("QUIET"),
                "提升成绩", 10000L, 20000L, List.of(Map.of("dayOfWeek", 6)), "ONLINE",
                "LOC-1", true, "ACTIVE", Instant.parse("2026-12-02T00:00:00Z"));
    }

    /** 测试夹具。 */
    private static final class Fixture {
        final StudentProfileRepository studentRepository = mock(StudentProfileRepository.class);
        final DemandProfileRepository demandRepository = mock(DemandProfileRepository.class);
        final ProfileExportController controller = new ProfileExportController(
                studentRepository, demandRepository, TOKEN);
    }
}
