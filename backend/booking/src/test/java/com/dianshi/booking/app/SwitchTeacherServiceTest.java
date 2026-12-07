package com.dianshi.booking.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.booking.statemachine.OrderStates;
import com.dianshi.settlement.port.SettlementPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T094 验收：教师端仅见原因码与脱敏描述，不见家长身份；同包换师次数被累计。
 */
class SwitchTeacherServiceTest {

    @Test
    @DisplayName("换师：未消课退款 + 待仲裁金额，同包换师次数累计")
    void switchAccumulatesCountPerOrder() {
        Fixture f = new Fixture();
        when(f.lessonRepository.countByOrderStatus(eq("O001"), any(Collection.class)))
                .thenReturn(3L); // 已消
        when(f.lessonRepository.countByOrderStatus(eq("O001"), eq(EnumSet.of(LessonStates.PENDING_ARBITRATION))))
                .thenReturn(1L);
        when(f.refundService.requestRefund("O001", "SWITCH_TEACHER", 900L))
                .thenReturn(new RefundView("RF1", 60000L, "PROCESSING", 3));

        SwitchTeacherService.SwitchResult first =
                f.service.switchTeacher("O001", "PACE_SLOW", 900L);
        SwitchTeacherService.SwitchResult second =
                f.service.switchTeacher("O001", "EFFECT", 900L);

        assertThat(first.refundableAmount()).isEqualTo(60000L);
        assertThat(first.pendingArbitrationAmount()).isEqualTo(15000L);
        assertThat(first.switchCount()).isEqualTo(1);
        assertThat(second.switchCount()).isEqualTo(2);
        assertThat(f.switchRepository.countByOrderNo("O001")).isEqualTo(2);
    }

    @Test
    @DisplayName("教师端通知：仅原因码与脱敏描述，不含家长/学生身份")
    void teacherNoticeIsDesensitized() {
        Fixture f = new Fixture();
        when(f.lessonRepository.countByOrderStatus(eq("O001"), any(Collection.class))).thenReturn(0L);
        when(f.refundService.requestRefund("O001", "SWITCH_TEACHER", 900L))
                .thenReturn(new RefundView("RF1", 120000L, "PROCESSING", 3));
        f.service.switchTeacher("O001", "STYLE_MISMATCH", 900L);

        List<SwitchTeacherService.SwitchNotice> notices = f.service.listForTeacher(100L);

        assertThat(notices).hasSize(1);
        SwitchTeacherService.SwitchNotice notice = notices.get(0);
        assertThat(notice.reasonCode()).isEqualTo("STYLE_MISMATCH");
        assertThat(notice.reasonText()).isEqualTo("教学风格不匹配");
        // 仅四个字段：switchNo/reasonCode/reasonText/createdAt
        assertThat(SwitchTeacherService.SwitchNotice.class.getRecordComponents())
                .extracting(component -> component.getName())
                .containsExactly("switchNo", "reasonCode", "reasonText", "createdAt");
    }

    @Test
    @DisplayName("原因码非法：400")
    void invalidReasonRejected() {
        Fixture f = new Fixture();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> f.service.switchTeacher("O001", "BAD", 900L))
                .isInstanceOf(com.dianshi.common.error.BusinessException.class);
    }

    /** 测试夹具：真实 OrderRefundService + 内存换师仓储。 */
    private static final class Fixture {
        final OrderRepository orderRepository = mock(OrderRepository.class);
        final LessonRepository lessonRepository = mock(LessonRepository.class);
        final SettlementPort settlementPort = mock(SettlementPort.class);
        final OrderRefundService refundService = mock(OrderRefundService.class);
        final InMemoryTeacherSwitchRepository switchRepository = new InMemoryTeacherSwitchRepository();
        final SwitchTeacherService service = new SwitchTeacherService(
                orderRepository, lessonRepository, refundService, switchRepository);

        Fixture() {
            when(orderRepository.findByOrderNo("O001")).thenReturn(Optional.of(new Order(
                    1L, "O001", 900L, 11L, 100L, 8, 15000L, 120000L, 1200, "T2",
                    OrderStates.IN_ESCROW, Instant.parse("2026-12-02T00:00:00Z"), "ESC-1", null,
                    Instant.parse("2026-12-02T00:00:00Z"))));
        }
    }

    /** 内存换师仓储。 */
    private static final class InMemoryTeacherSwitchRepository implements TeacherSwitchRepository {
        private final List<TeacherSwitch> records = new ArrayList<>();

        @Override
        public TeacherSwitch save(TeacherSwitch record) {
            records.add(record);
            return record;
        }

        @Override
        public long countByOrderNo(String orderNo) {
            return records.stream().filter(r -> r.orderNo().equals(orderNo)).count();
        }

        @Override
        public List<TeacherSwitch> listByTeacherId(long teacherId) {
            return records.stream().filter(r -> r.teacherId() == teacherId).toList();
        }
    }
}
