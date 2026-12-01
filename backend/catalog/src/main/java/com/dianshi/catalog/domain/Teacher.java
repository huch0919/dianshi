package com.dianshi.catalog.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 教师档案（表 teacher）。
 * <p>
 * JSON 列（subjectCodes/styleTags/availability）在仓储层以 Jackson 序列化写入；
 * baseLat/baseLon 对应 base_location（SRID 4326，Point(x=经度, y=纬度)）。
 * 档案编辑类字段允许为空，空缺列由数据库默认值填充（PENDING/600/T1/ACTIVE/JSON_ARRAY() 等）。
 */
public record Teacher(
        String teacherNo,
        long accountId,
        String displayName,
        String realNameRef,
        List<String> subjectCodes,
        String gradeBand,
        List<String> styleTags,
        int teachYears,
        VerifyStatus verifyStatus,
        Instant verifyAt,
        LocalDate certExpireAt,
        long pricePerLesson,
        Boolean onlineEnabled,
        Integer radiusM,
        Double baseLat,
        Double baseLon,
        Integer creditScore,
        String feeTier,
        List<Map<String, Object>> availability,
        String status,
        long version) {

    /** 审核状态流转：PENDING → APPROVED/REJECTED；已生效资质过期后置 EXPIRED。 */
    public enum VerifyStatus {
        PENDING, APPROVED, REJECTED, EXPIRED
    }
}
