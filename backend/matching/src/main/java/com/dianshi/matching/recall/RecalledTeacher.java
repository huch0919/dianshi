package com.dianshi.matching.recall;

/**
 * 召回命中的候选教师：distanceMeters 为 ES 按基准点计算的球面距离（米），
 * 无地理提示时为 null。
 */
public record RecalledTeacher(String teacherNo, Integer distanceMeters) {
}
