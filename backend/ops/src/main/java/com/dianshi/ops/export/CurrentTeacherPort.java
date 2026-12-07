package com.dianshi.ops.export;

import java.util.Optional;

/**
 * 当前教师编号解析端口（T090 导出入口）：由 bootstrap 适配 catalog。
 */
public interface CurrentTeacherPort {

    /** 按账号 id 解析教师业务编号；非教师账号返回 empty。 */
    Optional<String> teacherNoOf(long accountId);
}
