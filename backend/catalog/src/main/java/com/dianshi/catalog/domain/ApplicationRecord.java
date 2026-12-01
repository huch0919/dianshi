package com.dianshi.catalog.domain;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 教师入驻申请（表 application_record）。
 * <p>
 * certificates 为资质材料数组（类型/编号/图片引用等），rejectReasons 为驳回原因数组；
 * teacherNo 在审核通过建档后回填。
 */
public record ApplicationRecord(
        String applicationNo,
        long accountId,
        String teacherNo,
        String education,
        Integer teachYears,
        List<Map<String, Object>> certificates,
        String realNameRef,
        String status,
        List<String> rejectReasons,
        Instant submittedAt,
        Instant reviewedAt,
        Long reviewedBy) {
}
