package com.dianshi.reputation.credit;

import java.util.Optional;

/**
 * 当前教师身份解析端口（T106/T111 控制器使用）：由 bootstrap 适配 catalog。
 */
public interface TeacherIdentityPort {

    /** 按账号 id 解析教师业务编号与主键；非教师账号返回 empty。 */
    Optional<TeacherIdentity> byAccountId(long accountId);

    /**
     * 教师身份。
     *
     * @param teacherNo 教师业务编号
     * @param teacherId 教师主键
     */
    record TeacherIdentity(String teacherNo, long teacherId) {
    }
}
