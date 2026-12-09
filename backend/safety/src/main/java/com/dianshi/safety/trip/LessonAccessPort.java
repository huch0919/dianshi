package com.dianshi.safety.trip;

import java.time.Instant;
import java.util.Optional;

/**
 * 课次访问信息端口（002 移动端 T062/T064）：课次归属与预约时段。
 *
 * <p>safety 不跨域直查教师/订单表，由 bootstrap 适配实现（沿用 {@link TeacherLocationPort} 既有做法）。</p>
 */
public interface LessonAccessPort {

    /** 按课次编号取归属信息；课次不存在返回 empty。 */
    Optional<LessonAccess> findByLessonNo(String lessonNo);

    /**
     * 课次归属。
     *
     * @param teacherAccountId   课次教师的登录账号
     * @param guardianAccountId  课次所属学生的监护人账号
     * @param scheduledStart     预约开始（UTC）
     * @param scheduledEnd       预约结束（UTC）
     */
    record LessonAccess(long teacherAccountId, long guardianAccountId,
                        Instant scheduledStart, Instant scheduledEnd) {
    }
}
