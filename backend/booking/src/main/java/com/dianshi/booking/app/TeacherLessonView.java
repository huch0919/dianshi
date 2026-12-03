package com.dianshi.booking.app;

import java.time.Instant;
import java.util.List;

/**
 * 教师侧课次视图（契约 teacher-api TeacherLesson）。
 * <p>
 * 未成年人保护：studentNickname 仅昵称——不落、不返回学生真实姓名/学校/精确地址，
 * maskedFields 恒为空列表（敏感字段在视图构造期即不出现，而非返回后置空）。
 */
public record TeacherLessonView(
        String lessonNo,
        String orderNo,
        String status,
        Instant scheduledStart,
        Instant scheduledEnd,
        String mode,
        String studentNickname,
        boolean studentMinorFlag,
        List<String> maskedFields,
        Instant confirmDeadline,
        Instant teacherCheckinAt,
        String noShowParty,
        Instant noShowAt,
        Integer refundRatioBps) {
}
