package com.dianshi.reputation.credit;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 积分事件与快照仓储（T070，契约 data-model §10）。
 * <p>
 * {@code credit_event} append-only：仓储只提供 insert 与按教师/时间窗查询，
 * 不提供 update/delete（宪法 VI；验收 {@code UPDATE credit_event} 被拒绝）。
 * {@code credit_snapshot} 周期生成，按时间点回放 = 最近快照 + 其后事件 delta 之和。
 */
public interface CreditLedgerRepository {

    /** 追加积分事件（uk_source_type 冲突抛 DuplicateKeyException——同一事实不重复计分）。 */
    CreditEvent appendEvent(CreditEvent event);

    /** 按教师查事件（occurred_at 升序，回放基准）。 */
    List<CreditEvent> findEventsByTeacher(long teacherId, Instant from, Instant to);

    /** 最近一次快照（回放起点；无快照从 0 分起算）。 */
    Optional<CreditSnapshot> findLatestSnapshot(long teacherId, Instant before);

    /** 教师全部快照（快照序列，导出端口使用，T105）。 */
    List<CreditSnapshot> findSnapshotsByTeacher(long teacherId);

    /** 写入快照（周期生成）。 */
    CreditSnapshot saveSnapshot(CreditSnapshot snapshot);
}
