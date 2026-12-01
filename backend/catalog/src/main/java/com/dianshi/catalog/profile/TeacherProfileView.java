package com.dianshi.catalog.profile;

import java.time.LocalDate;
import java.util.List;

/**
 * 教师档案视图。exposureQuota 为曝光配额（M1 恒为 0）。
 */
public record TeacherProfileView(
        String teacherNo,
        String displayName,
        String verifyStatus,
        LocalDate certExpireAt,
        List<String> styleTags,
        int teachYears,
        long unitPrice,
        Boolean onlineEnabled,
        Integer radiusMeters,
        Integer creditScore,
        String feeTier,
        long exposureQuota,
        String status) {
}
