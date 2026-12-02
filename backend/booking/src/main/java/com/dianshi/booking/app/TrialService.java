package com.dianshi.booking.app;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.TreeMap;

import com.dianshi.booking.domain.NoShowParty;
import com.dianshi.booking.domain.TrialLesson;
import com.dianshi.booking.domain.TrialLessonRepository;
import com.dianshi.booking.schedule.AvailabilityCalendar;
import com.dianshi.booking.statemachine.TrialStates;
import com.dianshi.booking.web.TrialBookingCommand;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import com.dianshi.settlement.port.SettlementPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 试课预约应用服务（T045 + T042 幂等 + T109 取消入口）。
 * <ul>
 *   <li>归属校验：demand → student → guardian_account_id 必须等于当前账号（FORBIDDEN）；</li>
 *   <li>教师可约：verify_status=APPROVED 且 status=ACTIVE（否则 CONFLICT）；</li>
 *   <li>幂等键 trial:{studentNo}:{teacherNo}（scope TRIAL），请求指纹为规范化 cmd JSON 的
 *       SHA-256：同键同参重放同一 trialNo 且不重复落库，同键异参抛 409；</li>
 *   <li>幂等动作内先做档期双向冲突检查（不可用 → CONFLICT 携带 reason），再按
 *       dianshi.trial.discount-bps（默认 5000）计算明码低价落库（BOOKED，discount_used=1；
 *       uk_student_teacher_discount 冲突 → CONFLICT「同一师生仅享一次试课优惠」）；</li>
 *   <li>取消（cancelByGuardian）：≥开课前 2h → CANCELED + 10000bps 全退；&lt;2h → 家长爽约
 *       NO_SHOW_GUARDIAN + 5000bps 半退（T109 逻辑复用，取消只是入口之一）；</li>
 *   <li>退款（refundTrial）：仅 COMPLETED/NO_SHOW_TEACHER/NO_SHOW_GUARDIAN/CANCELED 可退，
 *       比例取 refund_ratio_bps（缺省 10000 全额），经 settlement 端口受理后推进 REFUNDED。</li>
 * </ul>
 */
@Service
public class TrialService {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration CANCEL_CUTOFF = Duration.ofHours(2);
    private static final int FULL_REFUND_BPS = 10000;
    private static final int HALF_REFUND_BPS = 5000;

    private final DemandProfileRepository demandRepository;
    private final StudentProfileRepository studentRepository;
    private final TeacherRepository teacherRepository;
    private final TrialLessonRepository trialLessonRepository;
    private final AvailabilityCalendar calendar;
    private final SettlementPort settlementPort;
    private final IdempotencyEngine idempotencyEngine;
    private final ObjectMapper objectMapper;
    private final int trialDiscountBps;

    public TrialService(DemandProfileRepository demandRepository,
                        StudentProfileRepository studentRepository,
                        TeacherRepository teacherRepository,
                        TrialLessonRepository trialLessonRepository,
                        AvailabilityCalendar calendar,
                        SettlementPort settlementPort,
                        IdempotencyEngine idempotencyEngine,
                        ObjectMapper objectMapper,
                        @Value("${dianshi.trial.discount-bps:5000}") int trialDiscountBps) {
        this.demandRepository = demandRepository;
        this.studentRepository = studentRepository;
        this.teacherRepository = teacherRepository;
        this.trialLessonRepository = trialLessonRepository;
        this.calendar = calendar;
        this.settlementPort = settlementPort;
        this.idempotencyEngine = idempotencyEngine;
        this.objectMapper = objectMapper;
        this.trialDiscountBps = trialDiscountBps;
    }

    /** 预约试课（契约 POST /v1/trials，201）：归属 → 教师可约 → 幂等 → 档期 → 明码低价落库。 */
    public TrialView bookTrial(long guardianAccountId, TrialBookingCommand cmd) throws Throwable {
        DemandProfile demand = demandRepository.findByDemandNoLatest(cmd.demandNo())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "需求档案不存在：" + cmd.demandNo()));
        StudentProfile student = studentRepository.findById(demand.studentId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND,
                        "学生档案不存在：studentId=" + demand.studentId()));
        if (student.guardianAccountId() != guardianAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权为他人需求预约试课");
        }
        Teacher teacher = teacherRepository.findByTeacherNo(cmd.teacherNo())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "教师不存在：" + cmd.teacherNo()));
        if (teacher.verifyStatus() != Teacher.VerifyStatus.APPROVED || !"ACTIVE".equals(teacher.status())) {
            throw new BusinessException(ErrorCode.CONFLICT, "教师当前不可预约");
        }
        return idempotencyEngine.execute(
                "trial:" + student.studentNo() + ":" + teacher.teacherNo(),
                "TRIAL",
                requestHash(cmd),
                TrialView.class,
                () -> book(student, teacher, cmd));
    }

    /**
     * 家长取消（T109 入口之一）：≥开课前 2h → CANCELED + 全额退款比例；
     * &lt;2h → 家长爽约 NO_SHOW_GUARDIAN + 半额退款比例。仅 BOOKED 可取消。
     */
    public TrialView cancelByGuardian(String trialNo, Instant now) {
        TrialLesson trial = requireTrial(trialNo);
        if (trial.status() != TrialStates.BOOKED) {
            throw new BusinessException(ErrorCode.CONFLICT, "仅已预约的试课可取消，当前：" + trial.status());
        }
        boolean aheadOfCutoff = !now.isAfter(trial.scheduledStart().minus(CANCEL_CUTOFF));
        if (aheadOfCutoff) {
            trialLessonRepository.markCanceled(trialNo, FULL_REFUND_BPS);
            return new TrialView(trialNo, TrialStates.CANCELED.name(), trial.price(),
                    trial.scheduledStart(), trial.scheduledEnd(), trial.noShowParty(), trial.noShowAt(),
                    FULL_REFUND_BPS);
        }
        trialLessonRepository.markNoShow(trialNo, NoShowParty.GUARDIAN, now, HALF_REFUND_BPS);
        return new TrialView(trialNo, TrialStates.NO_SHOW_GUARDIAN.name(), trial.price(),
                trial.scheduledStart(), trial.scheduledEnd(), NoShowParty.GUARDIAN.name(), now, HALF_REFUND_BPS);
    }

    /**
     * 试课退款（契约 POST /v1/trials/{trialNo}/refund，202）：归属校验后仅四个已结状态可退；
     * 金额 = price × refund_ratio_bps（缺省 10000 全额）/ 10000，经 settlement 端口受理
     * （以 trialNo 幂等）后推进 REFUNDED（guard 白名单校验）。
     * <p>已 REFUNDED 的重复申请与并发推进（updateStatus 0 行）均幂等重放首次回执——
     * settlement 以 trialNo 幂等，不产生第二条 refund_record（T049 验收）。</p>
     */
    public RefundView refundTrial(String trialNo, long guardianAccountId) {
        TrialLesson trial = requireTrial(trialNo);
        requireOwnership(trial, guardianAccountId);
        TrialStates status = trial.status();
        if (status == TrialStates.REFUNDED) {
            return replayRefund(trial);
        }
        if (status != TrialStates.COMPLETED && status != TrialStates.NO_SHOW_TEACHER
                && status != TrialStates.NO_SHOW_GUARDIAN && status != TrialStates.CANCELED) {
            throw new BusinessException(ErrorCode.CONFLICT, "当前状态不可退款：" + status);
        }
        TrialStates.assertTransition(status, TrialStates.REFUNDED);
        SettlementPort.RefundTicket ticket = requestRefundTicket(trial, status);
        if (trialLessonRepository.updateStatus(trialNo, status, TrialStates.REFUNDED) == 0) {
            // 并发下另一请求已推进 REFUNDED：退款流水由幂等键保证唯一，本次直接重放回执
            return new RefundView(ticket.refundNo(), ticket.amount(), ticket.status(), 3);
        }
        return new RefundView(ticket.refundNo(), ticket.amount(), ticket.status(), 3);
    }

    private RefundView replayRefund(TrialLesson trial) {
        SettlementPort.RefundTicket replayed = requestRefundTicket(trial, TrialStates.REFUNDED);
        return new RefundView(replayed.refundNo(), replayed.amount(), replayed.status(), 3);
    }

    private SettlementPort.RefundTicket requestRefundTicket(TrialLesson trial, TrialStates status) {
        int ratio = trial.refundRatioBps() == null ? FULL_REFUND_BPS : trial.refundRatioBps();
        long amount = trial.price() * ratio / 10_000;
        return settlementPort.requestTrialRefund(trial.trialNo(), amount, status.name());
    }

    /** 试课详情（契约 GET 实现超集）：含 T109 爽约三列的验收可见性。 */
    public TrialView getTrial(String trialNo, long guardianAccountId) {
        TrialLesson trial = requireTrial(trialNo);
        requireOwnership(trial, guardianAccountId);
        return viewOf(trial);
    }

    // ---------------------------------------------------------------- helpers

    private TrialView book(StudentProfile student, Teacher teacher, TrialBookingCommand cmd) {
        long teacherId = teacherRepository.findIdByTeacherNo(teacher.teacherNo())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "教师不存在：" + teacher.teacherNo()));
        AvailabilityCalendar.ConflictCheck conflict =
                calendar.check(teacherId, student.id(), cmd.startAt(), cmd.endAt());
        if (!conflict.available()) {
            throw new BusinessException(ErrorCode.CONFLICT, conflict.reason());
        }
        long price = Math.round(teacher.pricePerLesson() * (double) trialDiscountBps / 10_000d);
        String trialNo = nextTrialNo();
        TrialLesson trial = new TrialLesson(null, trialNo, student.id(), teacherId, cmd.matchNo(),
                cmd.startAt(), cmd.endAt(), cmd.mode(), price, TrialStates.BOOKED, true, null, null, null, null);
        try {
            trialLessonRepository.insert(trial);
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.CONFLICT, "同一师生仅享一次试课优惠");
        }
        return new TrialView(trialNo, TrialStates.BOOKED.name(), price,
                cmd.startAt(), cmd.endAt(), null, null, null);
    }

    private TrialLesson requireTrial(String trialNo) {
        return trialLessonRepository.findByTrialNo(trialNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "试课不存在：" + trialNo));
    }

    private void requireOwnership(TrialLesson trial, long guardianAccountId) {
        StudentProfile student = studentRepository.findById(trial.studentId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND,
                        "学生档案不存在：studentId=" + trial.studentId()));
        if (student.guardianAccountId() != guardianAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问他人试课记录");
        }
    }

    private static TrialView viewOf(TrialLesson trial) {
        return new TrialView(trial.trialNo(), trial.status().name(), trial.price(),
                trial.scheduledStart(), trial.scheduledEnd(), trial.noShowParty(), trial.noShowAt(),
                trial.refundRatioBps());
    }

    /** trialNo = "TR" + UTC 时间戳 + 6 位随机段。 */
    private static String nextTrialNo() {
        return "TR" + STAMP.format(Instant.now()) + String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    /**
     * 幂等请求指纹：规范化 cmd JSON（matchNo 丢 null、TreeMap 键序稳定）的 SHA-256。
     */
    private String requestHash(TrialBookingCommand cmd) {
        try {
            TreeMap<String, Object> canonical = new TreeMap<>();
            canonical.put("demandNo", cmd.demandNo());
            canonical.put("teacherNo", cmd.teacherNo());
            if (cmd.matchNo() != null) {
                canonical.put("matchNo", cmd.matchNo());
            }
            canonical.put("startAt", cmd.startAt() == null ? null : cmd.startAt().toString());
            canonical.put("endAt", cmd.endAt() == null ? null : cmd.endAt().toString());
            canonical.put("mode", cmd.mode());
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(objectMapper.writeValueAsBytes(canonical));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException("幂等请求指纹计算失败", e);
        }
    }
}
