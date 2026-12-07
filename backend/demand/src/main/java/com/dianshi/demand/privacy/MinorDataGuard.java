package com.dianshi.demand.privacy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.identity.pii.GuardianConsentRecord;
import com.dianshi.identity.pii.GuardianConsentRepository;

/**
 * 未成年人数据管控（T092，FR-038 / 宪法 VIII）：
 * <ul>
 *   <li><b>单独授权</b>：minor 学生必须有 {@code consent_ref} 且授权未撤回，否则新请求拒绝
 *       （{@code MINOR_CONSENT_REQUIRED}）；已完成订单结算不受影响（资金链路不经过本守卫）；</li>
 *   <li><b>字段白名单</b>：未成年人对外（教师端）仅可见昵称/学段；真实姓名、学校、精确住址、
 *       证件号、联系方式、行程轨迹一律不出现，并列入 {@code maskedFields}；</li>
 *   <li>本类为无状态静态守卫，调用方按需在读取学生数据的新请求入口执行，避免把 PII 扩散到
 *       业务对象。</li>
 * </ul>
 */
public final class MinorDataGuard {

    /** 未成年人教师端可见字段白名单。 */
    public static final Set<String> TEACHER_VISIBLE_FIELDS = Set.of("nickname", "gradeBand");

    /** 未成年人敏感字段（不在白名单内即屏蔽并列入 maskedFields）。 */
    public static final List<String> MINOR_BLOCKED_FIELDS = List.of(
            "realName", "school", "preciseAddress", "idCardNo", "contactPhone", "tripTrace");

    private MinorDataGuard() {
    }

    /**
     * 校验学生数据可用于新请求：成年人直接放行；未成年人要求授权存在且未撤回。
     *
     * @param student         学生档案
     * @param consentRepository 监护授权仓储
     * @throws BusinessException 未成年人缺授权或授权已撤回
     */
    public static void assertUsable(StudentProfile student, GuardianConsentRepository consentRepository) {
        if (student == null || !student.minorFlag()) {
            return;
        }
        if (student.consentRef() == null || student.consentRef().isBlank()) {
            throw new BusinessException(ErrorCode.MINOR_CONSENT_REQUIRED,
                    "未成年人缺少监护人单独授权：studentNo=" + student.studentNo());
        }
        GuardianConsentRecord consent = consentRepository.findByConsentRef(student.consentRef())
                .orElseThrow(() -> new BusinessException(ErrorCode.MINOR_CONSENT_REQUIRED,
                        "监护人授权记录不存在：consentRef=" + student.consentRef()));
        if (consent.revokedAt() != null) {
            throw new BusinessException(ErrorCode.MINOR_CONSENT_REQUIRED,
                    "监护人已撤回授权，学生数据不可用于新请求：studentNo=" + student.studentNo());
        }
    }

    /**
     * 按字段白名单裁剪学生数据（未成年人）：白名单内保留，其余字段移除并列入 maskedFields；
     * 非未成年人原样返回且 maskedFields 为空。
     */
    public static Filtered filterFields(StudentProfile student, Map<String, Object> fields) {
        Map<String, Object> source = fields == null ? Map.of() : fields;
        if (student == null || !student.minorFlag()) {
            return new Filtered(new LinkedHashMap<>(source), List.of());
        }
        Map<String, Object> allowed = new LinkedHashMap<>();
        List<String> masked = new java.util.ArrayList<>();
        source.forEach((key, value) -> {
            if (TEACHER_VISIBLE_FIELDS.contains(key)) {
                allowed.put(key, value);
            } else {
                masked.add(key);
            }
        });
        return new Filtered(allowed, List.copyOf(masked));
    }

    /** 裁剪结果：白名单字段 + 被屏蔽字段名列表（响应 maskedFields）。 */
    public record Filtered(Map<String, Object> fields, List<String> maskedFields) {
    }
}
