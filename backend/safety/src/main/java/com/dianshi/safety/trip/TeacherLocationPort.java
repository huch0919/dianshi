package com.dianshi.safety.trip;

import java.util.Optional;

/**
 * 教师授课基准点端口（T080 半径校验）：返回该课次教师的坐标与授课半径。
 * <p>
 * 由 catalog/booking 域适配实现（safety 不跨域直查教师档案）。
 */
public interface TeacherLocationPort {

    /** 课次对应教师的授课基准点与半径；查不到返回 empty。 */
    Optional<TeacherLocation> findByLessonNo(String lessonNo);

    /**
     * 授课基准点。
     *
     * @param latitude    纬度
     * @param longitude   经度
     * @param radiusMeters 授课半径（米）
     */
    record TeacherLocation(double latitude, double longitude, int radiusMeters) {
    }
}
