package com.dianshi.booking.app;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.TreeMap;

import com.dianshi.booking.domain.FeeTierTable;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.OrderStates;
import com.dianshi.booking.web.OrderCreateCommand;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.audit.AuditOutcome;
import com.dianshi.common.audit.Audited;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import com.dianshi.demand.guard.SubjectBlacklistGuard;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import com.dianshi.settlement.port.SettlementPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * 课时包下单应用服务（T047 锁价 + T042 幂等 + T043 审计 + T048 建账半段）。
 * <ul>
 *   <li>归属校验与教师可约（APPROVED + ACTIVE，否则 CONFLICT）同 TrialService；</li>
 *   <li>明码价格校验：expectedUnitPrice 非空且 ≠ teacher.pricePerLesson → CONFLICT「价格已变化」；
 *       unitPrice/platformFeeBps/feeTier 以成交快照落库（改价不回溯）；</li>
 *   <li>幂等键 order:{demandNo}:{packageLessons}（scope ORDER）；</li>
 *   <li>建账半段：订单落库后经 settlement 端口 openEscrowAccount(orderNo, totalAmount)
 *       开立托管账户（T048），托管入账回调由 EscrowEventListener → markEscrowDeposited 推进；</li>
 *   <li>方法返回 {@link AuditOutcome}（after = unit_price/platform_fee_bps/fee_tier），由
 *       AuditAspect 落 audit_log，Controller 解包 .data()（参照 VerifyReviewService 模式）。</li>
 * </ul>
 */
@Service
public class OrderService {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DemandProfileRepository demandRepository;
    private final StudentProfileRepository studentRepository;
    private final TeacherRepository teacherRepository;
    private final OrderRepository orderRepository;
    private final SettlementPort settlementPort;
    private final IdempotencyEngine idempotencyEngine;
    private final ObjectMapper objectMapper;
    private final LessonScheduler lessonScheduler;

    public OrderService(DemandProfileRepository demandRepository,
                        StudentProfileRepository studentRepository,
                        TeacherRepository teacherRepository,
                        OrderRepository orderRepository,
                        SettlementPort settlementPort,
                        IdempotencyEngine idempotencyEngine,
                        ObjectMapper objectMapper,
                        LessonScheduler lessonScheduler) {
        this.demandRepository = demandRepository;
        this.studentRepository = studentRepository;
        this.teacherRepository = teacherRepository;
        this.orderRepository = orderRepository;
        this.settlementPort = settlementPort;
        this.idempotencyEngine = idempotencyEngine;
        this.objectMapper = objectMapper;
        this.lessonScheduler = lessonScheduler;
    }

    /** 下单（契约 POST /v1/orders，201）：校验 → 锁价 → 幂等落库 → 托管建账。 */
    @Audited(action = "ORDER_CREATED", targetType = "ORDER")
    public AuditOutcome<OrderView> createOrder(long guardianAccountId, OrderCreateCommand cmd) throws Throwable {
        if (cmd.packageLessons() < 1 || cmd.packageLessons() > 200) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "课时数须在 1..200：" + cmd.packageLessons());
        }
        DemandProfile demand = demandRepository.findByDemandNoLatest(cmd.demandNo())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "需求档案不存在：" + cmd.demandNo()));
        // T093：学科类黑名单（订单创建入口），命中即拒绝且不落库
        SubjectBlacklistGuard.assertAllowed(demand.weakSubjects(), demand.learningGoal());
        StudentProfile student = studentRepository.findById(demand.studentId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND,
                        "学生档案不存在：studentId=" + demand.studentId()));
        if (student.guardianAccountId() != guardianAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权为他人需求下单");
        }
        Teacher teacher = teacherRepository.findByTeacherNo(cmd.teacherNo())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "教师不存在：" + cmd.teacherNo()));
        if (teacher.verifyStatus() != Teacher.VerifyStatus.APPROVED || !"ACTIVE".equals(teacher.status())) {
            throw new BusinessException(ErrorCode.CONFLICT, "教师当前不可接单");
        }
        long unitPrice = teacher.pricePerLesson();
        if (cmd.expectedUnitPrice() != null && cmd.expectedUnitPrice() != unitPrice) {
            throw new BusinessException(ErrorCode.CONFLICT, "价格已变化");
        }
        int feeBps = FeeTierTable.feeBpsOf(teacher.feeTier());

        OrderView view = idempotencyEngine.execute(
                "order:" + cmd.demandNo() + ":" + cmd.packageLessons(),
                "ORDER",
                requestHash(cmd),
                OrderView.class,
                () -> create(guardianAccountId, demand.studentId(), teacher, cmd, unitPrice, feeBps));
        return AuditOutcome.of(view.orderNo(), null, OrderAuditListener.afterOrder(view), null, view);
    }

    /**
     * 托管入账推进（T048 下半段，供 EscrowEventListener 调用）：
     * CREATED→PAID→IN_ESCROW 连续推进（白名单边），任一步 0 行（已推进/终态）幂等跳过；
     * escrow_txn_no 每次回填。IN_ESCROW 之后重复收事件不变（幂等）。
     * <p>
     * IN_ESCROW 推进成功后触发 T054（booking 半）自动排课：按订单 package_lessons 生成
     * seq 1..N 课次（{@link LessonScheduler} 内部先查已有，重复事件零写入）。
     */
    public void markEscrowDeposited(String orderNo, String escrowTxnNo) {
        orderRepository.updateStatus(orderNo, OrderStates.CREATED, OrderStates.PAID);
        int rows = orderRepository.updateStatus(orderNo, OrderStates.PAID, OrderStates.IN_ESCROW);
        orderRepository.updateEscrowTxnNo(orderNo, escrowTxnNo);
        if (rows > 0) {
            lessonScheduler.scheduleForOrder(orderNo);
        }
    }

    /** 订单详情（契约 GET 实现超集）：归属校验后返回成交快照与托管流水。 */
    public OrderView getOrder(String orderNo, long guardianAccountId) {
        Order order = orderRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "订单不存在：" + orderNo));
        if (order.guardianAccountId() != guardianAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问他人订单");
        }
        return viewOf(order);
    }

    // ---------------------------------------------------------------- helpers

    private OrderView create(long guardianAccountId, long studentId, Teacher teacher,
                             OrderCreateCommand cmd, long unitPrice, int feeBps) {
        long teacherId = teacherRepository.findIdByTeacherNo(teacher.teacherNo())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "教师不存在：" + teacher.teacherNo()));
        String orderNo = nextOrderNo();
        Order order = new Order(null, orderNo, guardianAccountId, studentId, teacherId,
                cmd.packageLessons(), unitPrice, unitPrice * cmd.packageLessons(), feeBps,
                teacher.feeTier(), OrderStates.CREATED, null, null, null, null);
        orderRepository.insert(order);
        // T048 建账半段：settlement 以 orderNo 幂等开立托管账户（期望总额由 booking 写入供一致性校验）
        settlementPort.openEscrowAccount(orderNo, order.totalAmount());
        return viewOf(order);
    }

    private static OrderView viewOf(Order order) {
        return new OrderView(order.orderNo(), order.status().name(), order.packageLessons(),
                order.unitPrice(), order.totalAmount(), order.platformFeeBps(), order.escrowTxnNo(),
                order.feeTier());
    }

    /** orderNo = "O" + UTC 时间戳 + 6 位随机段。 */
    private static String nextOrderNo() {
        return "O" + STAMP.format(java.time.Instant.now())
                + String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    /** 幂等请求指纹：规范化 cmd JSON（expectedUnitPrice 丢 null、TreeMap 键序稳定）的 SHA-256。 */
    private String requestHash(OrderCreateCommand cmd) {
        try {
            TreeMap<String, Object> canonical = new TreeMap<>();
            canonical.put("demandNo", cmd.demandNo());
            canonical.put("teacherNo", cmd.teacherNo());
            canonical.put("packageLessons", cmd.packageLessons());
            if (cmd.expectedUnitPrice() != null) {
                canonical.put("expectedUnitPrice", cmd.expectedUnitPrice());
            }
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(objectMapper.writeValueAsBytes(canonical));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException("幂等请求指纹计算失败", e);
        }
    }
}
