package com.dianshi.demand.student;

import java.time.Instant;

/**
 * 学生档案（表 student_profile）。
 * <p>
 * minor_flag 由 grade_band 派生（PRIMARY/JUNIOR → 1，SENIOR/ADULT → 0），不采集出生日期；
 * 未成年人 consent_ref 必须指向有效的 pii_guardian_consent 记录，否则建档失败。
 */
public record StudentProfile(
        Long id,
        String studentNo,
        long guardianAccountId,
        String personRef,
        String nickname,
        String gradeBand,
        String gradeYear,
        boolean minorFlag,
        String consentRef,
        String status,
        Instant createdAt) {

    /** 未成年人判定：PRIMARY/JUNIOR → true，SENIOR/ADULT → false。 */
    public static boolean isMinor(String gradeBand) {
        return "PRIMARY".equals(gradeBand) || "JUNIOR".equals(gradeBand);
    }
}
