package com.dianshi.demand.export;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.common.export.ExportSlice;
import com.dianshi.common.export.InternalTokenGuard;
import com.dianshi.common.export.SubjectType;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import com.dianshi.demand.privacy.MinorDataGuard;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * demand 域只读导出端口（T102，internal-export-api.yaml）：
 * <ul>
 *   <li>返回学生档案与其需求档案（含版本链），仅限 {@code subjectNo} 对应主体；</li>
 *   <li>未成年人切片置 {@code minorMasked=true}，{@code blockedFields} 列示真实姓名、学校、
 *       精确住址、证件号、联系方式、行程轨迹（{@link MinorDataGuard#MINOR_BLOCKED_FIELDS}）；</li>
 *   <li>不返回监护人账号 id，避免导出其他监护人的档案。</li>
 * </ul>
 */
@RestController
public class ProfileExportController {

    private static final String DOMAIN = "demand";

    private final StudentProfileRepository studentRepository;
    private final DemandProfileRepository demandRepository;
    private final String internalToken;

    public ProfileExportController(StudentProfileRepository studentRepository,
                                   DemandProfileRepository demandRepository,
                                   @Value("${dianshi.export.internal-token:internal-dev-token}") String internalToken) {
        this.studentRepository = studentRepository;
        this.demandRepository = demandRepository;
        this.internalToken = internalToken;
    }

    @GetMapping("/internal/export/demand/{subjectNo}/profiles")
    public ExportSlice exportProfiles(
            @PathVariable String subjectNo,
            @RequestParam String subjectType,
            @RequestHeader(value = "X-Internal-Token", required = false) String token) {
        InternalTokenGuard.assertValid(token, internalToken);
        SubjectType type = SubjectType.parse(subjectType);

        List<StudentProfile> students = resolveStudents(type, subjectNo);
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean minor = false;
        for (StudentProfile student : students) {
            minor = minor || student.minorFlag();
            rows.add(profileRow(student));
            for (DemandProfile demand : demandRepository.findAllByStudentId(student.id())) {
                rows.add(demandRow(demand));
            }
        }
        return minor
                ? ExportSlice.minorMasked(DOMAIN, subjectNo, rows, MinorDataGuard.MINOR_BLOCKED_FIELDS)
                : ExportSlice.of(DOMAIN, subjectNo, rows);
    }

    private List<StudentProfile> resolveStudents(SubjectType type, String subjectNo) {
        if (type == SubjectType.STUDENT) {
            return studentRepository.findByStudentNo(subjectNo).map(List::of).orElse(List.of());
        }
        if (type == SubjectType.GUARDIAN) {
            return studentRepository.listByGuardianAccountId(parseAccountId(subjectNo));
        }
        // 教师主体在 demand 域无档案
        return List.of();
    }

    private static long parseAccountId(String subjectNo) {
        try {
            return Long.parseLong(subjectNo);
        } catch (NumberFormatException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "监护主体编号必须为账号 id：" + subjectNo);
        }
    }

    private static Map<String, Object> profileRow(StudentProfile student) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("recordType", "STUDENT_PROFILE");
        row.put("studentNo", student.studentNo());
        row.put("nickname", student.nickname());
        row.put("gradeBand", student.gradeBand());
        row.put("gradeYear", student.gradeYear());
        row.put("minorFlag", student.minorFlag());
        row.put("status", student.status());
        row.put("createdAt", student.createdAt());
        return row;
    }

    private static Map<String, Object> demandRow(DemandProfile demand) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("recordType", "DEMAND");
        row.put("demandNo", demand.demandNo());
        row.put("version", demand.version());
        row.put("weakSubjects", demand.weakSubjects());
        row.put("personalityTags", demand.personalityTags());
        row.put("learningGoal", demand.learningGoal());
        row.put("budgetMin", demand.budgetMin());
        row.put("budgetMax", demand.budgetMax());
        row.put("timeSlots", demand.timeSlots());
        row.put("mode", demand.mode());
        row.put("locationRef", demand.locationRef());
        row.put("active", demand.active());
        row.put("status", demand.status());
        row.put("createdAt", demand.createdAt());
        return row;
    }
}
