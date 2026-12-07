package com.dianshi.safety.trip;

/**
 * 行程共享状态端口（T080）：首访打卡前必须已开启行程共享。
 * <p>
 * 由 booking/lesson 域适配实现（safety 不直接依赖其仓储）。
 */
public interface TripSharePort {

    /** 该课次是否已开启行程共享。 */
    boolean isEnabled(String lessonNo);
}
