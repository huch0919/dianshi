package com.dianshi.booking.app;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.booking.domain.FeeTierTable;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.OrderStates;
import com.dianshi.booking.web.OrderCreateCommand;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.audit.AuditOutcome;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import com.dianshi.settlement.port.SettlementPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T047/T042/T043 服务层验收（Mockito，仓储全 mock；幂等引擎用与真实语义一致的仿真）：
 * 明码价格校验 409、费率档位映射、幂等重放、@Audited 快照、托管入账推进与重复事件幂等。
 */
class OrderServiceTest {

    private DemandProfileRepository demandRepository;
    private StudentProfileRepository studentRepository;
    private TeacherRepository teacherRepository;
    private OrderRepository orderRepository;
    private SettlementPort settlementPort;
    private IdempotencyEngine idempotencyEngine;
    private LessonScheduler lessonScheduler;
    private OrderService service;

    private OrderCreateCommand cmd;

    @BeforeEach
    void setUp() {
        demandRepository = mock(DemandProfileRepository.class);
        studentRepository = mock(StudentProfileRepository.class);
        teacherRepository = mock(TeacherRepository.class);
        orderRepository = mock(OrderRepository.class);
        settlementPort = mock(SettlementPort.class);
        idempotencyEngine = mock(IdempotencyEngine.class);
        lessonScheduler = mock(LessonScheduler.class);
        service = new OrderService(demandRepository, studentRepository, teacherRepository,
                orderRepository, settlementPort, idempotencyEngine, new ObjectMapper(), lessonScheduler);
        stubHappyPath();
        stubIdempotencyEngine();
        cmd = new OrderCreateCommand("D1", "T1", 20, null);
        AuditContext.set(777L, "GUARDIAN");
    }

    @AfterEach
    void tearDown() {
        AuditContext.clear();
    }

    // ---------------------------------------------------------------- 明码价格（T047）

    @Test
    void expectedUnitPriceMismatchConflicts() throws Throwable {
        OrderCreateCommand stale = new OrderCreateCommand("D1", "T1", 20, 9999L);
        assertThatThrownBy(() -> service.createOrder(777L, stale))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(ex.getMessage()).contains("价格已变化");
                });
        verify(orderRepository, never()).insert(any(Order.class));
        verify(settlementPort, never()).openEscrowAccount(anyString(), anyLong());
    }

    @Test
    void feeTierMapsToPlatformFeeBps() throws Throwable {
        // T1→1200（教师档位 T1）
        OrderView view = service.createOrder(777L, cmd).data();
        assertThat(view.platformFeeBps()).isEqualTo(1200);
        assertThat(view.totalAmount()).isEqualTo(300000L);
        assertThat(view.status()).isEqualTo("CREATED");

        ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).insert(captor.capture());
        Order inserted = captor.getValue();
        assertThat(inserted.platformFeeBps()).isEqualTo(1200);
        assertThat(inserted.feeTier()).isEqualTo("T1");
        assertThat(inserted.unitPrice()).as("unit_price 快照取教师现价").isEqualTo(15000L);
        assertThat(inserted.status()).isEqualTo(OrderStates.CREATED);
        verify(settlementPort).openEscrowAccount(eq(inserted.orderNo()), eq(300000L));
    }

    @Test
    void feeTierTableCoversAllTiersAndRejectsUnknown() {
        assertThat(FeeTierTable.feeBpsOf("T1")).isEqualTo(1200);
        assertThat(FeeTierTable.feeBpsOf("T2")).isEqualTo(1000);
        assertThat(FeeTierTable.feeBpsOf("T3")).isEqualTo(800);
        assertThatThrownBy(() -> FeeTierTable.feeBpsOf("T9"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode().httpStatus()).isEqualTo(422));
    }

    // ---------------------------------------------------------------- 幂等（T042）

    @Test
    void sameCommandReplaysSameOrderWithoutSecondInsert() throws Throwable {
        OrderView first = service.createOrder(777L, cmd).data();
        OrderView second = service.createOrder(777L, cmd).data();

        assertThat(second.orderNo()).isEqualTo(first.orderNo());
        assertThat(second.unitPrice()).isEqualTo(first.unitPrice());
        verify(orderRepository, times(1)).insert(any(Order.class));
        verify(settlementPort, times(1)).openEscrowAccount(anyString(), anyLong());
    }

    // ---------------------------------------------------------------- 审计（T043）

    @Test
    void auditedOutcomeCarriesPricingSnapshot() throws Throwable {
        AuditOutcome<OrderView> outcome = service.createOrder(777L, cmd);

        assertThat(outcome.targetNo()).isEqualTo(outcome.data().orderNo());
        Map<String, Object> after = (Map<String, Object>) outcome.after();
        assertThat(after).containsEntry("unit_price", 15000L)
                .containsEntry("platform_fee_bps", 1200)
                .containsEntry("fee_tier", "T1");
        assertThat(AuditContext.actorAccountId()).isEqualTo(777L);
    }

    // ---------------------------------------------------------------- 托管入账（T048 事件侧）

    @Test
    void markEscrowDepositedAdvancesCreatedToInEscrowAndPersistsTxn() {
        when(orderRepository.updateStatus("O1", OrderStates.PAID, OrderStates.IN_ESCROW)).thenReturn(1);

        service.markEscrowDeposited("O1", "TXN-9");

        verify(orderRepository).updateStatus("O1", OrderStates.CREATED, OrderStates.PAID);
        verify(orderRepository).updateStatus("O1", OrderStates.PAID, OrderStates.IN_ESCROW);
        verify(orderRepository).updateEscrowTxnNo("O1", "TXN-9");
        // T054（booking 半）：IN_ESCROW 推进成功后触发自动排课
        verify(lessonScheduler).scheduleForOrder("O1");
    }

    @Test
    void repeatedEscrowEventIsIdempotent() {
        when(orderRepository.updateStatus(anyString(), any(), any())).thenReturn(0);

        service.markEscrowDeposited("O1", "TXN-9");
        service.markEscrowDeposited("O1", "TXN-9");

        // 0 行幂等跳过不抛错，escrow_txn_no 仍每次回填；IN_ESCROW 未推进成功不触发排课
        verify(orderRepository, times(2)).updateStatus("O1", OrderStates.CREATED, OrderStates.PAID);
        verify(orderRepository, times(2)).updateStatus("O1", OrderStates.PAID, OrderStates.IN_ESCROW);
        verify(orderRepository, times(2)).updateEscrowTxnNo("O1", "TXN-9");
        verify(lessonScheduler, never()).scheduleForOrder(anyString());
    }

    // ---------------------------------------------------------------- 参数与归属校验

    @Test
    void packageLessonsOutOfRangeConflictsAsBadRequest() {
        assertThatThrownBy(() -> service.createOrder(777L, new OrderCreateCommand("D1", "T1", 0, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        assertThatThrownBy(() -> service.createOrder(777L, new OrderCreateCommand("D1", "T1", 201, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        verify(orderRepository, never()).insert(any(Order.class));
    }

    @Test
    void teacherNotActiveConflicts() {
        when(teacherRepository.findByTeacherNo("T1"))
                .thenReturn(Optional.of(teacher(Teacher.VerifyStatus.APPROVED, "FROZEN")));
        assertThatThrownBy(() -> service.createOrder(777L, cmd))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    void guardianMismatchForbidden() {
        assertThatThrownBy(() -> service.createOrder(888L, cmd))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        verify(orderRepository, never()).insert(any(Order.class));
    }

    @Test
    void getOrderChecksOwnership() {
        Order order = new Order(1L, "O1", 777L, 101L, 201L, 20, 15000L, 300000L, 1200,
                "T1", OrderStates.CREATED, null, null, null, Instant.now());
        when(orderRepository.findByOrderNo("O1")).thenReturn(Optional.of(order));

        OrderView view = service.getOrder("O1", 777L);
        assertThat(view.orderNo()).isEqualTo("O1");
        assertThat(view.platformFeeBps()).isEqualTo(1200);
        assertThat(view.escrowTxnNo()).isNull();

        assertThatThrownBy(() -> service.getOrder("O1", 888L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> service.getOrder("O-NOT-EXIST", 777L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    // ---------------------------------------------------------------- fixtures & helpers

    private void stubHappyPath() {
        when(demandRepository.findByDemandNoLatest("D1")).thenReturn(Optional.of(demand()));
        when(studentRepository.findById(101L)).thenReturn(Optional.of(student()));
        when(teacherRepository.findByTeacherNo("T1"))
                .thenReturn(Optional.of(teacher(Teacher.VerifyStatus.APPROVED, "ACTIVE")));
        when(teacherRepository.findIdByTeacherNo("T1")).thenReturn(Optional.of(201L));
    }

    /** 与真实 IdempotencyEngine 语义一致的仿真：同键同参重放、同键异参抛 409。 */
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
}
