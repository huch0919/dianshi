package com.dianshi.reputation.export;

import java.util.OptionalLong;

/**
 * 教师编号 → 教师 id 解析端口（T105）：reputation 不直连 catalog 仓储，由 bootstrap 适配。
 */
public interface TeacherIdPort {

    /** 教师不存在时返回空。 */
    OptionalLong findTeacherId(String teacherNo);
}
