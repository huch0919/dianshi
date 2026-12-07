package com.dianshi.catalog.export;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.catalog.credential.CredentialRecord;
import com.dianshi.catalog.credential.CredentialRepository;
import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.export.ExportSlice;
import com.dianshi.common.export.InternalTokenGuard;
import com.dianshi.common.export.SubjectType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * catalog 域只读导出端口（T103，internal-export-api.yaml）：教师档案、资质、时段、单价。
 * <p>仅返回本教师数据；不含订单、评价等跨域字段（出现即视为越界）。</p>
 */
@RestController
public class TeacherExportController {

    private static final String DOMAIN = "catalog";

    private final TeacherRepository teacherRepository;
    private final CredentialRepository credentialRepository;
    private final String internalToken;

    public TeacherExportController(TeacherRepository teacherRepository,
                                   CredentialRepository credentialRepository,
                                   @Value("${dianshi.export.internal-token:internal-dev-token}") String internalToken) {
        this.teacherRepository = teacherRepository;
        this.credentialRepository = credentialRepository;
        this.internalToken = internalToken;
    }

    @GetMapping("/internal/export/catalog/{subjectNo}/teacher")
    public ExportSlice exportTeacher(
            @PathVariable String subjectNo,
            @RequestParam String subjectType,
            @RequestHeader(value = "X-Internal-Token", required = false) String token) {
        InternalTokenGuard.assertValid(token, internalToken);
        SubjectType type = SubjectType.parse(subjectType);
        if (type != SubjectType.TEACHER) {
            return ExportSlice.of(DOMAIN, subjectNo, List.of());
        }
        Teacher teacher = teacherRepository.findByTeacherNo(subjectNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "教师不存在：" + subjectNo));

        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(profileRow(teacher));
        for (CredentialRecord credential : credentialRepository.listByTeacherNo(subjectNo)) {
            rows.add(credentialRow(credential));
        }
        return ExportSlice.of(DOMAIN, subjectNo, rows);
    }

    private static Map<String, Object> profileRow(Teacher teacher) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("recordType", "TEACHER_PROFILE");
        row.put("teacherNo", teacher.teacherNo());
        row.put("displayName", teacher.displayName());
        row.put("subjectCodes", teacher.subjectCodes());
        row.put("gradeBand", teacher.gradeBand());
        row.put("styleTags", teacher.styleTags());
        row.put("teachYears", teacher.teachYears());
        row.put("verifyStatus", teacher.verifyStatus() == null ? null : teacher.verifyStatus().name());
        row.put("verifyAt", teacher.verifyAt());
        row.put("certExpireAt", teacher.certExpireAt());
        row.put("pricePerLesson", teacher.pricePerLesson());
        row.put("onlineEnabled", teacher.onlineEnabled());
        row.put("radiusM", teacher.radiusM());
        row.put("baseLat", teacher.baseLat());
        row.put("baseLon", teacher.baseLon());
        row.put("creditScore", teacher.creditScore());
        row.put("feeTier", teacher.feeTier());
        row.put("availability", teacher.availability());
        row.put("status", teacher.status());
        return row;
    }

    private static Map<String, Object> credentialRow(CredentialRecord credential) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("recordType", "CREDENTIAL");
        row.put("credentialNo", credential.credentialNo());
        row.put("type", credential.type());
        row.put("certNo", credential.certNo());
        row.put("issuedAt", credential.issuedAt());
        row.put("expireAt", credential.expireAt());
        row.put("channel", credential.channel());
        row.put("verifiedAt", credential.verifiedAt());
        row.put("status", credential.status());
        return row;
    }
}
