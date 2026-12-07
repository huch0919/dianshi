package com.dianshi.booking.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.dianshi.booking.domain.Lesson;
import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.booking.statemachine.OrderStates;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.export.ExportSlice;
import com.dianshi.demand.student.StudentProfileRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T104 验收：返回订单与课次明细；响应中不出现任何资金金额字段（settlement_ledger 字段名扫描为零）。
 */
class TransactionExportControllerTest {

    private static final String TOKEN = "test-internal-token";

    @Test
    @DisplayName("教师主体：订单 + 课次明细，无任何资金字段")
    void exportsOrdersAndLessonsWithoutMoney() {
        Fixture f = new Fixture();
        when(f.teacherRepository.findIdByTeacherNo("T001")).thenReturn(Optional.of(100L));
        Order order = order("O001", 100L);
        when(f.orderRepository.listByTeacher(100L)).thenReturn(List.of(order));
        when(f.lessonRepository.listByOrderNo("O001")).thenReturn(List.of(lesson("L001", "O001")));

        ExportSlice slice = f.controller.exportTransactions("T001", "TEACHER", TOKEN);

        assertThat(slice.domain()).isEqualTo("booking");
        assertThat(slice.rowCount()).isEqualTo(2);
        assertThat(slice.rows().get(0)).containsEntry("recordType", "ORDER")
                .containsEntry("orderNo", "O001")
                .containsEntry("packageLessons", 8);
        assertThat(slice.rows().get(1)).containsEntry("recordType", "LESSON")
                .containsEntry("lessonNo", "L001")
                .containsEntry("status", "CONFIRMED")
                .containsEntry("confirmedAt", Instant.parse("2026-12-03T10:00:00Z"));

        // 资金字段扫描：金额/单价/平台费/结算流水一律不得出现
        assertThat(slice.rows()).allSatisfy(row -> assertThat(row.keySet()).noneMatch(key -> {
            String lower = key.toLowerCase();
            return lower.contains("amount") || lower.contains("price") || lower.contains("fee")
                    || lower.contains("gross") || lower.contains("net") || lower.contains("settle")
                    || lower.contains("ledger");
        }));
    }

    @Test
    @DisplayName("学生主体：经学号解析学生 id")
    void studentSubjectResolvesStudentId() {
        Fixture f = new Fixture();
        var student = new com.dianshi.demand.student.StudentProfile(11L, "S001", 900L, "PS-S001",
                "小点", "PRIMARY", "2026", true, "GC1", "ACTIVE", Instant.parse("2026-12-01T00:00:00Z"));
        when(f.studentRepository.findByStudentNo("S001")).thenReturn(Optional.of(student));
        when(f.orderRepository.listByStudent(11L)).thenReturn(List.of(order("O002", 100L)));
        when(f.lessonRepository.listByOrderNo("O002")).thenReturn(List.of());

        ExportSlice slice = f.controller.exportTransactions("S001", "STUDENT", TOKEN);

        assertThat(slice.rowCount()).isEqualTo(1);
        assertThat(slice.rows().get(0)).containsEntry("orderNo", "O002");
    }

    private static Order order(String orderNo, long teacherId) {
        return new Order(1L, orderNo, 900L, 11L, teacherId, 8, 15000L, 120000L, 1200,
                "T2", OrderStates.IN_ESCROW, Instant.parse("2026-12-02T00:00:00Z"),
                "ESC-1", null, Instant.parse("2026-12-02T00:00:00Z"));
    }

    private static Lesson lesson(String lessonNo, String orderNo) {
        return new Lesson(1L, lessonNo, orderNo, 1, 100L, 11L, null,
                Instant.parse("2026-12-03T09:00:00Z"), Instant.parse("2026-12-03T10:00:00Z"),
                "ONLINE", Instant.parse("2026-12-03T08:55:00Z"), Instant.parse("2026-12-05T10:00:00Z"),
                Instant.parse("2026-12-03T10:00:00Z"), LessonStates.CONFIRMED, null, null, null,
                Instant.parse("2026-12-02T00:00:00Z"));
    }

    /** 测试夹具。 */
    private static final class Fixture {
        final OrderRepository orderRepository = mock(OrderRepository.class);
        final LessonRepository lessonRepository = mock(LessonRepository.class);
        final TeacherRepository teacherRepository = mock(TeacherRepository.class);
        final StudentProfileRepository studentRepository = mock(StudentProfileRepository.class);
        final TransactionExportController controller = new TransactionExportController(
                orderRepository, lessonRepository, teacherRepository, studentRepository, TOKEN);
    }
}
