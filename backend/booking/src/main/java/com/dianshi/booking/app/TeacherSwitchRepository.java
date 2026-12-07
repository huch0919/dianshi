package com.dianshi.booking.app;

import java.util.List;

/**
 * 换师记录仓储（T094）。
 */
public interface TeacherSwitchRepository {

    TeacherSwitch save(TeacherSwitch record);

    /** 同一课时包（订单）累计换师次数。 */
    long countByOrderNo(String orderNo);

    /** 教师端可见的换师记录（该教师被换下的事件）。 */
    List<TeacherSwitch> listByTeacherId(long teacherId);
}
