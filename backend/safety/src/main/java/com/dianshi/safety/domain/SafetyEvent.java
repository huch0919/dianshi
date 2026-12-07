package com.dianshi.safety.domain;

import java.time.Instant;

/**
 * 安全事件（表 {@code safety_event}，T076）。
 * <p>
 * 求助/打卡记录<b>不可物理删除</b>（数据库触发器兜底）；保留期 90 天后仅清理
 * {@code latitude/longitude}，{@code summary} 与状态摘要永久保留。
 *
 * @param id          主键
 * @param sosNo       求助单号（打卡记录用 CK 前缀）
 * @param lessonNo    课次业务编号
 * @param eventType   事件类型 SOS/CHECKIN
 * @param status      状态 TRIGGERED/NOTIFIED/HANDLING/CLOSED
 * @param summary     事件摘要（保留期后仍保留）
 * @param latitude    触发纬度（可为 null，保留期清理后为空）
 * @param longitude   触发经度（可为 null）
 * @param triggeredAt 触发时间（UTC）
 */
public record SafetyEvent(
        Long id,
        String sosNo,
        String lessonNo,
        EventType eventType,
        Status status,
        String summary,
        Double latitude,
        Double longitude,
        Instant triggeredAt) {

    /** 事件类型。 */
    public enum EventType {
        SOS, CHECKIN
    }

    /** 事件状态（与 T074 状态机同名）。 */
    public enum Status {
        TRIGGERED, NOTIFIED, HANDLING, CLOSED
    }

    /** 坐标是否已被保留期任务清理。 */
    public boolean coordinatesPurged() {
        return latitude == null && longitude == null;
    }
}
