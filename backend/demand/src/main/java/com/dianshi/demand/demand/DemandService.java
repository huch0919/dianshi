package com.dianshi.demand.demand;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.demand.guard.SubjectBlacklistGuard;
import com.dianshi.demand.privacy.MinorDataGuard;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import com.dianshi.demand.web.DemandCreateCommand;
import com.dianshi.identity.pii.GuardianConsentRecord;
import com.dianshi.identity.pii.GuardianConsentRepository;
import com.dianshi.identity.pii.GuardianConsentService;
import org.springframework.stereotype.Service;

/**
 * 需求档案服务：建档（T032）与版本化更新（T031）。
 * <ul>
 *   <li>必填校验：weakSubjects/budgetMin/budgetMax/timeSlots/mode/learningGoal/studentNo/gradeBand
 *       非空，缺失抛 {@link ErrorCode#MINOR_CONSENT_REQUIRED}——契约 POST /v1/demands 仅声明
 *       201/422 两种响应，42200 为平台唯一的 422 错误码，故以该码承载「参数校验失败」
 *       （响应 message 已注明缺失字段），HTTP 状态 422 与契约一致；</li>
 *   <li>取值校验：budgetMax ≥ budgetMin > 0、mode/gradeBand 枚举、OFFLINE 必填 locationHint，
 *       违反抛 {@link ErrorCode#BAD_REQUEST}；</li>
 *   <li>未成年人规则：minor_flag 由 grade_band 派生（PRIMARY/JUNIOR→1），不采集出生日期；
 *       minor 时 guardianConsent 必填且 confirmed=true（缺失或未确认 → 42200），授权记录写
 *       pii_guardian_consent 并回填 consent_ref；senior/adult → NOT_REQUIRED；</li>
 *   <li>版本化：createDemand 新链 version=1（同学生已有版本时按 countByStudentId 顺延并
 *       失效旧版本）；updateDemand 旧版本 active=0 后插入 version+1。</li>
 * </ul>
 */
@Service
public class DemandService {

    private static final Set<String> GRADE_BANDS = Set.of("PRIMARY", "JUNIOR", "SENIOR", "ADULT");
    private static final Set<String> MODES = Set.of("ONLINE", "OFFLINE", "EITHER");
    private static final String DEFAULT_CONSENT_CHANNEL = "APP";
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final StudentProfileRepository studentRepository;
    private final DemandProfileRepository demandRepository;
    private final GuardianConsentService consentService;
    private final GuardianConsentRepository consentRepository;

    public DemandService(StudentProfileRepository studentRepository,
                         DemandProfileRepository demandRepository,
                         GuardianConsentService consentService,
                         GuardianConsentRepository consentRepository) {
        this.studentRepository = studentRepository;
        this.demandRepository = demandRepository;
        this.consentService = consentService;
        this.consentRepository = consentRepository;
    }

    /** 创建需求档案：先校验后落库（校验失败零写入）。 */
    public DemandView createDemand(long guardianAccountId, DemandCreateCommand cmd) {
        validate(cmd);
        boolean minor = StudentProfile.isMinor(cmd.gradeBand());
        DemandCreateCommand.GuardianConsent consent = cmd.guardianConsent();
        if (minor && (consent == null || !consent.confirmed())) {
            throw new BusinessException(ErrorCode.MINOR_CONSENT_REQUIRED,
                    "未成年人建档缺少监护人同意（gradeBand=" + cmd.gradeBand() + "）");
        }

        StudentProfile student = studentRepository.findByStudentNo(cmd.studentNo()).orElse(null);
        String personRef = student == null ? "PS-" + cmd.studentNo() : student.personRef();
        String consentRef = null;
        String consentStatus = "NOT_REQUIRED";
        if (minor) {
            GuardianConsentRecord record = consentService.createConsent(
                    personRef, consent.policyVersion(), consentChannel(consent), true);
            consentRef = record.consentRef();
            consentStatus = consentService.statusOf(record);
        }
        if (student == null) {
            student = insertStudent(guardianAccountId, cmd, minor, consentRef);
        }

        String demandNo = nextDemandNo();
        long studentId = student.id();
        int version = (int) demandRepository.countByStudentId(studentId) + 1;
        if (version > 1) {
            demandRepository.deactivateOlder(studentId, version);
        }
        Instant createdAt = Instant.now();
        DemandProfile demand = new DemandProfile(null, demandNo, studentId, version,
                cmd.weakSubjects(), cmd.personalityTags(), cmd.learningGoal(),
                cmd.budgetMin(), cmd.budgetMax(), cmd.timeSlots(), cmd.mode(),
                locationRefOf(cmd), true, "ACTIVE", createdAt);
        demandRepository.insertNewVersion(demand);
        return toView(cmd, demand, student, consentStatus, consentRef);
    }

    /** 修改需求档案：校验归属后旧版本 active=0、插入 version+1 新版本（禁止覆盖历史）。 */
    public DemandView updateDemand(String demandNo, DemandCreateCommand cmd) {
        validate(cmd);
        DemandProfile latest = demandRepository.findByDemandNoLatest(demandNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "需求档案不存在：" + demandNo));
        StudentProfile student = studentRepository.findById(latest.studentId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND,
                        "学生档案不存在：studentId=" + latest.studentId()));
        // T092：撤回授权后，新请求不得再使用该未成年人学生数据
        MinorDataGuard.assertUsable(student, consentRepository);
        Long actorAccountId = AuditContext.actorAccountId();
        if (actorAccountId == null || actorAccountId != student.guardianAccountId()) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权修改他人需求档案");
        }

        int newVersion = latest.version() + 1;
        demandRepository.deactivateOlder(student.id(), newVersion);
        Instant createdAt = Instant.now();
        DemandProfile demand = new DemandProfile(null, demandNo, student.id(), newVersion,
                cmd.weakSubjects(), cmd.personalityTags(), cmd.learningGoal(),
                cmd.budgetMin(), cmd.budgetMax(), cmd.timeSlots(), cmd.mode(),
                locationRefOf(cmd), true, "ACTIVE", createdAt);
        demandRepository.insertNewVersion(demand);

        String consentStatus;
        String consentRef;
        if (student.minorFlag()) {
            consentRef = student.consentRef();
            consentStatus = consentStatusOf(consentRef);
        } else {
            consentStatus = "NOT_REQUIRED";
            consentRef = null;
        }
        return toView(cmd, demand, student, consentStatus, consentRef);
    }

    /** 监护人名下当前有效需求列表（家长端选择发起匹配）。 */
    public List<DemandSummary> listMyDemands(long guardianAccountId) {
        return demandRepository.listActiveByGuardian(guardianAccountId);
    }

    // ---------------------------------------------------------------- helpers

    /**
     * 必填与取值校验。缺失必填字段抛 42200（HTTP 422，契约 ValidationFailed），
     * 取值不合法抛 40000（HTTP 400）。校验先于任何落库动作，失败时零写入。
     */
    private void validate(DemandCreateCommand cmd) {
        List<String> missing = new ArrayList<>();
        if (cmd.studentNo() == null || cmd.studentNo().isBlank()) {
            missing.add("studentNo");
        }
        if (cmd.gradeBand() == null || cmd.gradeBand().isBlank()) {
            missing.add("gradeBand");
        }
        if (cmd.weakSubjects() == null || cmd.weakSubjects().isEmpty()) {
            missing.add("weakSubjects");
        }
        if (cmd.learningGoal() == null || cmd.learningGoal().isBlank()) {
            missing.add("learningGoal");
        }
        if (cmd.budgetMin() == null) {
            missing.add("budgetMin");
        }
        if (cmd.budgetMax() == null) {
            missing.add("budgetMax");
        }
        if (cmd.timeSlots() == null || cmd.timeSlots().isEmpty()) {
            missing.add("timeSlots");
        }
        if (cmd.mode() == null || cmd.mode().isBlank()) {
            missing.add("mode");
        }
        if (!missing.isEmpty()) {
            throw new BusinessException(ErrorCode.MINOR_CONSENT_REQUIRED,
                    "缺少必填字段：" + String.join("、", missing));
        }
        // T093：学科类黑名单（需求创建入口），命中即拒绝且不落库
        SubjectBlacklistGuard.assertAllowed(cmd.weakSubjects(), cmd.learningGoal());
        if (!GRADE_BANDS.contains(cmd.gradeBand())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "学段不合法：" + cmd.gradeBand());
        }
        if (!MODES.contains(cmd.mode())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "授课模式不合法：" + cmd.mode());
        }
        if (cmd.budgetMin() <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "预算下限必须大于 0");
        }
        if (cmd.budgetMax() < cmd.budgetMin()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "预算上限不能低于预算下限");
        }
        if ("OFFLINE".equals(cmd.mode()) && (cmd.locationHint() == null || cmd.locationHint().isBlank())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "线下模式必须填写上课地点");
        }
    }

    private StudentProfile insertStudent(long guardianAccountId, DemandCreateCommand cmd,
                                         boolean minor, String consentRef) {
        String studentNo = cmd.studentNo();
        StudentProfile profile = new StudentProfile(null, studentNo, guardianAccountId,
                "PS-" + studentNo, "学生" + studentNo.substring(Math.max(0, studentNo.length() - 4)),
                cmd.gradeBand(), null, minor, consentRef, "ACTIVE", Instant.now());
        long id = studentRepository.insert(profile);
        return new StudentProfile(id, profile.studentNo(), profile.guardianAccountId(),
                profile.personRef(), profile.nickname(), profile.gradeBand(), profile.gradeYear(),
                minor, consentRef, profile.status(), profile.createdAt());
    }

    private String consentChannel(DemandCreateCommand.GuardianConsent consent) {
        return consent.channel() == null || consent.channel().isBlank()
                ? DEFAULT_CONSENT_CHANNEL : consent.channel();
    }

    private String consentStatusOf(String consentRef) {
        if (consentRef == null) {
            return "NOT_REQUIRED";
        }
        return consentRepository.findByConsentRef(consentRef)
                .map(consentService::statusOf)
                .orElse("GRANTED");
    }

    /** demandNo = "D" + UTC 时间戳 + 6 位随机段（共 21 字符）。 */
    private static String nextDemandNo() {
        return "D" + STAMP.format(Instant.now()) + String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    /** 上课地点引用：真实地址不落业务库明文，仅存 LOC- 前缀引用（真实地址加密落 ds_pii 属 M6 后续）。 */
    private static String locationRefOf(DemandCreateCommand cmd) {
        if (cmd.locationHint() == null || cmd.locationHint().isBlank()) {
            return null;
        }
        return "LOC-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    private static DemandView toView(DemandCreateCommand cmd, DemandProfile demand, StudentProfile student,
                                     String consentStatus, String consentRef) {
        return new DemandView(cmd.studentNo(), cmd.gradeBand(), demand.weakSubjects(),
                demand.personalityTags(), demand.learningGoal(), demand.budgetMin(), demand.budgetMax(),
                demand.timeSlots(), demand.mode(), cmd.locationHint(),
                demand.demandNo(), demand.version(), demand.createdAt(),
                student.minorFlag(), consentStatus, consentRef, List.of());
    }
}
