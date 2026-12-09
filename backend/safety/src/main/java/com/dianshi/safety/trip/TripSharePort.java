package com.dianshi.safety.trip;

import java.time.Duration;

/**
 * 行程共享状态端口（T080）：首访打卡前必须已开启行程共享。
 * <p>
 * 实现可切换：{@code dianshi.trip.store=redis|memory}（默认 redis，002 移动端 T011）。
 */
public interface TripSharePort {

    /** 该课次是否已开启行程共享。 */
    boolean isEnabled(String lessonNo);

    /**
     * 开启/关闭某课次的行程共享（002 移动端 T011/T064：教师开关端点调用）。
     * 默认不支持——测试用 lambda 桩无需实现；Redis/内存实现覆写本方法。
     *
     * @param lessonNo 课次编号
     * @param enabled  是否开启
     * @param ttl      状态保留时长（Redis 实现用作键 TTL；null 由实现取默认）
     */
    default void setEnabled(String lessonNo, boolean enabled, Duration ttl) {
        throw new UnsupportedOperationException("当前 TripSharePort 实现不支持写入");
    }
}
