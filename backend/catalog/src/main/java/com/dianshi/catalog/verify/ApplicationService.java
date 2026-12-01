package com.dianshi.catalog.verify;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.catalog.domain.ApplicationRecord;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * 教师入驻提交：以「账户 + submit」为幂等键走 {@link IdempotencyEngine}，重放首次结果。
 * <p>
 * 业务规则：
 * <ul>
 *   <li>同账号已存在 PENDING 申请时直接返回该申请，不重复建单；</li>
 *   <li>首次提交同步创建 teacher 档案行（PENDING、单价默认 0、JSON 列默认空数组）；</li>
 *   <li>被驳回（REJECTED）/已过期（EXPIRED）教师重新提交时按状态机推进回 PENDING；</li>
 *   <li>已通过（APPROVED）教师禁止重复提交（否则审核将陷入无合法迁移的死态）。</li>
 * </ul>
 */
@Service
public class ApplicationService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(ZoneOffset.UTC);

    private final TeacherRepository teacherRepository;
    private final IdempotencyEngine idempotencyEngine;
    private final ObjectMapper objectMapper;

    public ApplicationService(TeacherRepository teacherRepository,
                              IdempotencyEngine idempotencyEngine,
                              ObjectMapper objectMapper) {
        this.teacherRepository = teacherRepository;
        this.idempotencyEngine = idempotencyEngine;
        this.objectMapper = objectMapper;
    }

    public ApplicationView submit(long accountId, ApplicationSubmitCommand cmd) {
        validate(accountId, cmd);
        String idemKey = "application:" + accountId + ":submit";
        String requestHash = sha256Hex(canonicalJson(cmd));
        try {
            return idempotencyEngine.execute(idemKey, "APPLICATION", requestHash, ApplicationView.class,
                    () -> doSubmit(accountId, cmd));
        } catch (RuntimeException | Error ex) {
            throw ex;
        } catch (Throwable ex) {
            throw new IllegalStateException("入驻提交失败", ex);
        }
    }

    private ApplicationView doSubmit(long accountId, ApplicationSubmitCommand cmd) {
        Optional<ApplicationRecord> latest = teacherRepository.findLatestApplicationByAccountId(accountId);
        if (latest.isPresent() && "PENDING".equals(latest.get().status())) {
            return ApplicationView.from(latest.get());
        }

        Teacher existing = teacherRepository.findByAccountId(accountId).orElse(null);
        String teacherNo;
        if (existing == null) {
            teacherNo = nextNo("T");
            teacherRepository.insert(new Teacher(
                    teacherNo,
                    accountId,
                    resolveDisplayName(cmd.education(), accountId),
                    cmd.realNameRef(),
                    List.of(),
                    "PRIMARY",
                    List.of(),
                    cmd.teachYears() == null ? 0 : cmd.teachYears(),
                    Teacher.VerifyStatus.PENDING,
                    null,
                    null,
                    0L,
                    Boolean.FALSE,
                    null,
                    null,
                    null,
                    null,
                    null,
                    List.of(),
                    "ACTIVE",
                    0L));
        } else {
            teacherNo = existing.teacherNo();
            if (existing.verifyStatus() == Teacher.VerifyStatus.APPROVED) {
                throw new BusinessException(ErrorCode.CONFLICT, "资质审核已通过，无需重复提交入驻申请");
            }
            if (existing.verifyStatus() != Teacher.VerifyStatus.PENDING) {
                VerifyStateMachine.assertTransition(existing.verifyStatus(), Teacher.VerifyStatus.PENDING);
                teacherRepository.updateVerifyStatus(teacherNo, existing.verifyStatus(),
                        Teacher.VerifyStatus.PENDING, null, null);
            }
        }

        ApplicationRecord record = new ApplicationRecord(nextNo("AP"), accountId, teacherNo,
                cmd.education(), cmd.teachYears(), cmd.certificates(), cmd.realNameRef(),
                "PENDING", null, Instant.now(), null, null);
        teacherRepository.insertApplication(record);
        return ApplicationView.from(record);
    }

    private void validate(long accountId, ApplicationSubmitCommand cmd) {
        if (accountId <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "accountId 非法");
        }
        if (cmd == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "入驻指令不能为空");
        }
        if (cmd.realNameRef() == null || cmd.realNameRef().isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "realNameRef 不能为空");
        }
        if (cmd.certificates() == null || cmd.certificates().isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "certificates 不能为空");
        }
    }

    /** 展示名约定：education（缺省为“教师”）+ 账号尾部 4 位，展示名截断至 64 字符内。 */
    private static String resolveDisplayName(String education, long accountId) {
        String base = education == null || education.isBlank() ? "教师" : education.trim();
        String suffix = String.format("%04d", accountId % 10000);
        if (base.length() + suffix.length() > 63) {
            base = base.substring(0, 63 - suffix.length());
        }
        return base + suffix;
    }

    private static String nextNo(String prefix) {
        String tail = String.format("%06d", RANDOM.nextInt(1_000_000));
        return prefix + TIMESTAMP.format(Instant.now()) + tail;
    }

    private String canonicalJson(ApplicationSubmitCommand cmd) {
        try {
            return objectMapper.writeValueAsString(cmd);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("入驻指令序列化失败", e);
        }
    }

    private static String sha256Hex(String payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 摘要不可用", e);
        }
    }
}
