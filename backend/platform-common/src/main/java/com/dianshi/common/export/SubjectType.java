package com.dianshi.common.export;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;

/**
 * 导出主体类型（internal-export-api.yaml 的 {@code subjectType} 枚举）。
 */
public enum SubjectType {
    TEACHER, GUARDIAN, STUDENT;

    /** 解析查询参数，非法取值返回 400。 */
    public static SubjectType parse(String value) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少 subjectType");
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "subjectType 不合法：" + value);
        }
    }
}
