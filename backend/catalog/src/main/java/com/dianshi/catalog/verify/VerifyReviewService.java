package com.dianshi.catalog.verify;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.catalog.domain.ApplicationRecord;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.catalog.search.TeacherIndexPort;
import com.dianshi.common.audit.AuditOutcome;
import com.dianshi.common.audit.Audited;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.mq.OutboxPublisher;
import org.springframework.stereotype.Service;

/**
 * 运营资质审核：教师行与申请行按状态机原子推进，方法标注 {@code @Audited} 留痕（audit_log）。
 * <ul>
 *   <li>approve：PENDING → APPROVED，教师置 verifyAt 与 certExpireAt（取资质里最早的到期日），并同步 ES 索引；</li>
 *   <li>reject：PENDING → REJECTED，写入驳回原因，并从 ES 索引摘除；</li>
 *   <li>两种结果都在状态落库后经 {@link OutboxPublisher} 发布 VERIFY_RESULT（topic notify），
 *       由 bootstrap 消费端翻译为订阅消息下发（T058），订阅消息失败不影响审核结果。</li>
 * </ul>
 */
@Service
public class VerifyReviewService {

    private final TeacherRepository teacherRepository;
    private final TeacherIndexPort teacherIndexPort;
    private final OutboxPublisher outboxPublisher;

    public VerifyReviewService(TeacherRepository teacherRepository, TeacherIndexPort teacherIndexPort,
                               OutboxPublisher outboxPublisher) {
        this.teacherRepository = teacherRepository;
        this.teacherIndexPort = teacherIndexPort;
        this.outboxPublisher = outboxPublisher;
    }

    @Audited(action = "TEACHER_VERIFY_APPROVE", targetType = "APPLICATION")
    public AuditOutcome<ApplicationView> approve(String applicationNo, Long operator) {
        ApplicationRecord application = requireApplication(applicationNo);
        Teacher teacher = resolveTeacher(application);
        VerifyStateMachine.assertTransition(teacher.verifyStatus(), Teacher.VerifyStatus.APPROVED);

        Instant reviewedAt = Instant.now();
        LocalDate certExpireAt = earliestCertExpireAt(application.certificates());
        if (teacherRepository.updateVerifyStatus(teacher.teacherNo(), teacher.verifyStatus(),
                Teacher.VerifyStatus.APPROVED, reviewedAt, certExpireAt) == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "教师资质状态已被并发处理，请刷新后重试");
        }
        teacherRepository.updateApplicationStatus(applicationNo, "APPROVED", null, reviewedAt, operator);
        // 状态落库后立即写 outbox（本地消息表，发送失败可重试），审核结果通知由此可靠投递
        outboxPublisher.publish("VERIFY_RESULT", applicationNo,
                verifyPayload(applicationNo, application.accountId(), "APPROVED", null));

        Teacher approved = teacherRepository.findByTeacherNo(teacher.teacherNo()).orElse(teacher);
        teacherIndexPort.indexTeacher(approved);
        return AuditOutcome.of(applicationNo, application.status(), "APPROVED", null,
                new ApplicationView(applicationNo, "APPROVED", null, application.submittedAt(),
                        application.education(), application.teachYears()));
    }

    @Audited(action = "TEACHER_VERIFY_REJECT", targetType = "APPLICATION")
    public AuditOutcome<ApplicationView> reject(String applicationNo, List<String> reasons, Long operator) {
        if (reasons == null || reasons.stream().allMatch(reason -> reason == null || reason.isBlank())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "驳回原因不能为空");
        }
        List<String> cleaned = reasons.stream().filter(reason -> reason != null && !reason.isBlank())
                .map(String::trim)
                .toList();
        ApplicationRecord application = requireApplication(applicationNo);
        Teacher teacher = resolveTeacher(application);
        VerifyStateMachine.assertTransition(teacher.verifyStatus(), Teacher.VerifyStatus.REJECTED);

        Instant reviewedAt = Instant.now();
        if (teacherRepository.updateVerifyStatus(teacher.teacherNo(), teacher.verifyStatus(),
                Teacher.VerifyStatus.REJECTED, null, null) == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "教师资质状态已被并发处理，请刷新后重试");
        }
        teacherRepository.updateApplicationStatus(applicationNo, "REJECTED", cleaned, reviewedAt, operator);
        outboxPublisher.publish("VERIFY_RESULT", applicationNo,
                verifyPayload(applicationNo, application.accountId(), "REJECTED", String.join("；", cleaned)));

        teacherIndexPort.removeTeacher(teacher.teacherNo());
        return AuditOutcome.of(applicationNo, application.status(), "REJECTED", String.join("；", cleaned),
                new ApplicationView(applicationNo, "REJECTED", cleaned, application.submittedAt(),
                        application.education(), application.teachYears()));
    }

    /**
     * VERIFY_RESULT 载荷：接收人用 teacherAccountId（bootstrap 侧再解析 accountNo），
     * result 为 APPROVED/REJECTED，reason 仅在驳回时携带。
     */
    private static Map<String, Object> verifyPayload(String applicationNo, long teacherAccountId,
                                                     String result, String reason) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "VERIFY_RESULT");
        payload.put("teacherAccountId", teacherAccountId);
        payload.put("applicationNo", applicationNo);
        payload.put("result", result);
        if (reason != null && !reason.isBlank()) {
            payload.put("reason", reason);
        }
        payload.put("occurredAt", Instant.now().toString());
        return payload;
    }

    private ApplicationRecord requireApplication(String applicationNo) {
        return teacherRepository.findApplicationByNo(applicationNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "入驻申请不存在: " + applicationNo));
    }

    private Teacher resolveTeacher(ApplicationRecord application) {
        Teacher teacher = application.teacherNo() == null
                ? null
                : teacherRepository.findByTeacherNo(application.teacherNo()).orElse(null);
        if (teacher == null) {
            teacher = teacherRepository.findByAccountId(application.accountId()).orElse(null);
        }
        if (teacher == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "申请对应的教师档案不存在: " + application.applicationNo());
        }
        return teacher;
    }

    /** 资质到期日取全部资质里最早的 expireAt（约束最紧的一张），缺失时为 null。 */
    private static LocalDate earliestCertExpireAt(List<Map<String, Object>> certificates) {
        LocalDate earliest = null;
        if (certificates == null) {
            return null;
        }
        for (Map<String, Object> certificate : certificates) {
            LocalDate expireAt = toLocalDate(certificate.get("expireAt"));
            if (expireAt != null && (earliest == null || expireAt.isBefore(earliest))) {
                earliest = expireAt;
            }
        }
        return earliest;
    }

    private static LocalDate toLocalDate(Object value) {
        if (value instanceof LocalDate date) {
            return date;
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return LocalDate.parse(text.trim());
            } catch (DateTimeParseException ignored) {
                return null;
            }
        }
        return null;
    }
}
