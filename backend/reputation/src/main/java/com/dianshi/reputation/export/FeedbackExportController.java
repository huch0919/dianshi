package com.dianshi.reputation.export;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.export.ExportSlice;
import com.dianshi.common.export.InternalTokenGuard;
import com.dianshi.common.export.SubjectType;
import com.dianshi.reputation.credit.CreditLedgerRepository;
import com.dianshi.reputation.credit.CreditSnapshot;
import com.dianshi.reputation.domain.Review;
import com.dianshi.reputation.domain.ReviewRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * reputation 域只读导出端口（T105，internal-export-api.yaml）：评价明细与积分快照序列。
 * <ul>
 *   <li>家长/学生身份脱敏：仅输出「角色 + 账号」的 SHA-256 哈希前缀，不含原账号 id；</li>
 *   <li>积分只输出分值、曝光配额、派单优先级与费率档位，无任何金额字段；</li>
 *   <li>{@code X-Internal-Token} 无效返回 401。</li>
 * </ul>
 */
@RestController
public class FeedbackExportController {

    private static final String DOMAIN = "reputation";

    private final ReviewRepository reviewRepository;
    private final CreditLedgerRepository creditLedgerRepository;
    private final TeacherIdPort teacherIdPort;
    private final String internalToken;

    public FeedbackExportController(ReviewRepository reviewRepository,
                                    CreditLedgerRepository creditLedgerRepository,
                                    TeacherIdPort teacherIdPort,
                                    @Value("${dianshi.export.internal-token:internal-dev-token}") String internalToken) {
        this.reviewRepository = reviewRepository;
        this.creditLedgerRepository = creditLedgerRepository;
        this.teacherIdPort = teacherIdPort;
        this.internalToken = internalToken;
    }

    @GetMapping("/internal/export/reputation/{subjectNo}/feedback")
    public ExportSlice exportFeedback(
            @PathVariable String subjectNo,
            @RequestParam String subjectType,
            @RequestHeader(value = "X-Internal-Token", required = false) String token) {
        InternalTokenGuard.assertValid(token, internalToken);
        SubjectType type = SubjectType.parse(subjectType);
        if (type != SubjectType.TEACHER) {
            return ExportSlice.of(DOMAIN, subjectNo, List.of());
        }
        long teacherId = teacherIdPort.findTeacherId(subjectNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "教师不存在：" + subjectNo));

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Review review : reviewRepository.findByTeacherId(teacherId)) {
            rows.add(reviewRow(review));
        }
        for (CreditSnapshot snapshot : creditLedgerRepository.findSnapshotsByTeacher(teacherId)) {
            rows.add(snapshotRow(snapshot));
        }
        return ExportSlice.of(DOMAIN, subjectNo, rows);
    }

    private static Map<String, Object> reviewRow(Review review) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("recordType", "REVIEW");
        row.put("reviewNo", review.reviewNo());
        row.put("orderNo", review.orderNo());
        row.put("lessonNo", review.lessonNo());
        row.put("reviewerRole", review.reviewerRole().name());
        row.put("reviewerHash", reviewerHash(review.reviewerRole(), review.reviewerAccountId()));
        row.put("scores", Map.of(
                "clarity", review.scores().clarity(),
                "patience", review.scores().patience(),
                "effectiveness", review.scores().effectiveness(),
                "punctuality", review.scores().punctuality()));
        row.put("content", review.content());
        row.put("weightBps", review.weightBps());
        row.put("weightReason", review.weightReason());
        row.put("proxyFlag", review.proxyFlag());
        row.put("status", review.status().name());
        row.put("createdAt", review.createdAt());
        return row;
    }

    private static Map<String, Object> snapshotRow(CreditSnapshot snapshot) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("recordType", "CREDIT_SNAPSHOT");
        row.put("snapshotAt", snapshot.snapshotAt());
        row.put("score", snapshot.score());
        row.put("exposureQuota", snapshot.exposureQuota());
        row.put("priorityLevel", snapshot.priorityLevel());
        row.put("feeTier", snapshot.feeTier());
        return row;
    }

    /** 评价人身份哈希：输出 16 位十六进制前缀，不可逆推账号。 */
    static String reviewerHash(Review.ReviewerRole role, long accountId) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((role.name() + ":" + accountId).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, 16);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }
}
