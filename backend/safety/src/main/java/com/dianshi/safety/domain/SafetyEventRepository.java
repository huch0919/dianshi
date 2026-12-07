package com.dianshi.safety.domain;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 安全事件仓储（T076）：只提供插入、查询与坐标清理，<b>不提供删除</b>
 * （数据库 BEFORE DELETE 触发器再兜底拒绝）。
 */
public interface SafetyEventRepository {

    /** 落库（uk_sos_no 冲突抛 DuplicateKeyException）。 */
    SafetyEvent save(SafetyEvent event);

    Optional<SafetyEvent> findBySosNo(String sosNo);

    /** 该课次最近一条指定类型事件（SOS 合并判定用）。 */
    Optional<SafetyEvent> findLatestByLesson(String lessonNo, SafetyEvent.EventType eventType);

    List<SafetyEvent> findAll();

    /**
     * 清理截止时间之前的坐标，返回更新行数。
     * <p>
     * 只置空 {@code latitude/longitude}，{@code summary} 与状态保持不变（验收：事件摘要保留）。
     */
    int purgeCoordinatesBefore(Instant cutoff);
}
