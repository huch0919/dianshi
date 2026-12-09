package com.dianshi.safety.trip;

import java.time.Instant;

/**
 * 节点式行程位置点（002 移动端 T061，data-model §2）。
 * 只追加：不可修改、不可删除（库层触发器拦截 DELETE），90 天后仅清理坐标。
 */
public record TripPoint(
        Long id,
        String pointNo,
        String lessonNo,
        String pointType,
        Double latitude,
        Double longitude,
        Integer accuracyM,
        String source,
        Instant recordedAt,
        Instant createdAt) {

    public static final String TYPE_DEPART = "DEPART";
    public static final String TYPE_ARRIVE = "ARRIVE";
    public static final String TYPE_MANUAL = "MANUAL";

    public static final String SOURCE_DEVICE = "DEVICE";
    public static final String SOURCE_MANUAL_CONFIRM = "MANUAL_CONFIRM";
}
