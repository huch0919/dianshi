package com.dianshi.reputation.credit;

import java.time.Instant;

/**
 * 积分快照（表 {@code credit_snapshot}，data-model §10）。
 * <p>
 * 快照周期生成（{@code CreditReplayJob} 按自然月调度），权威值由
 * 「最近快照 + 其后事件 delta 之和」回放得到；快照冗余
 * {@code teacher.credit_score} 字段（data-model §1）。
 * 积分只影响曝光配额、派单优先级与费率档位（FR-026），
 * 档位变更只写下一自然月生效记录（回溯不生效）。
 *
 * @param id            主键
 * @param teacherId     教师 id
 * @param snapshotAt    快照时间（周期生成基准，次月 1 日 00:00:00Z）
 * @param score         该时点分值
 * @param exposureQuota 曝光配额（FR-026 权益一）
 * @param priorityLevel 派单优先级（FR-026 权益二）
 * @param feeTier       费率档位 T1/T2/T3（FR-026 权益三）
 */
public record CreditSnapshot(
        Long id,
        long teacherId,
        Instant snapshotAt,
        int score,
        int exposureQuota,
        int priorityLevel,
        String feeTier) {
}
