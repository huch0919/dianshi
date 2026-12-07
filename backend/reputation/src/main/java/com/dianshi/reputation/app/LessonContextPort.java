package com.dianshi.reputation.app;

import java.util.Optional;

/**
 * 课次上下文解析端口（T066 控制器使用）：由 bootstrap 适配 booking。
 */
public interface LessonContextPort {

    /** 按课次编号解析订单、教师与家长账号；不存在返回 empty。 */
    Optional<LessonContext> byLessonNo(String lessonNo);

    /**
     * 课次上下文。
     *
     * @param orderNo           订单编号
     * @param teacherId         教师主键
     * @param guardianAccountId 家长账号
     */
    record LessonContext(String orderNo, long teacherId, long guardianAccountId) {
    }
}
