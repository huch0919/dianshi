package com.dianshi.reputation.credit;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import com.dianshi.reputation.audit.ReputationAuditListener;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

/**
 * 积分台账服务（T070，契约 data-model §10「任意时点分值 = 最近快照 + 其后事件 delta 之和」）。
 * <ul>
 *   <li><b>append-only</b>：{@link #append} 直插 {@code credit_event}，不提供更新/删除；
 *       {@code uk_source_type (source_no, event_type)} 兜底同一事实不重复计分；</li>
 *   <li><b>按时间点回放</b>：{@link #replayScoreAt} 从最近快照起累加其后事件 delta，
 *       得到任意 {@code occurred_at} 时点的权威分值；</li>
 *   <li><b>快照周期生成</b>：{@link #generateSnapshot} 以次月 1 日 00:00:00Z 为
 *       {@code snapshot_at} 落 {@code credit_snapshot}——档位变更只写下一自然月生效记录，
 *       回溯不生效（T065 验收延伸，FR-026）；</li>
 *   <li><b>快照冗余</b>：快照 score 回写 {@code teacher.credit_score} 由调用方（Job）驱动，
 *       本服务只产出 {@link CreditSnapshot}。</li>
 * </ul>
 */
@Service
public class CreditLedger {

    /** 默认曝光配额（FR-026 权益一；快照缺省 10，档位调整由费率策略覆盖）。 */
    static final int DEFAULT_EXPOSURE_QUOTA = 10;

    /** 默认派单优先级（FR-026 权益二；1 最高、3 最低，600 分基准）。 */
    static final int DEFAULT_PRIORITY_LEVEL = 2;

    /** 默认费率档位（FR-026 权益三；T1/T2/T3）。 */
    static final String DEFAULT_FEE_TIER = "T1";

    private final CreditLedgerRepository repository;
    private final ReputationAuditListener auditListener;

    /** 测试/无审计场景构造（T070 单测直接使用）。 */
    public CreditLedger(CreditLedgerRepository repository) {
        this(repository, null);
    }

    @Autowired
    public CreditLedger(CreditLedgerRepository repository,
                        @Nullable ReputationAuditListener auditListener) {
        this.repository = repository;
        this.auditListener = auditListener;
    }

    /**
     * 追加积分事件。{@code eventNo} 由本方法生成（幂等由 uk_source_type 兜底）。
     *
     * @param teacherId 教师 id
     * @param eventType 事件类型（白名单七类）
     * @param sourceNo  来源单据号
     * @param delta     分值变化（可负）
     * @param occurredAt 事实发生时间
     * @return 已落库事件
     */
    public CreditEvent append(long teacherId, CreditEvent.CreditEventType eventType,
                              String sourceNo, int delta, Instant occurredAt) {
        String eventNo = "CE" + Long.toHexString(occurredAt.toEpochMilli())
                + String.format("%06d", sourceNo.hashCode() & 0xFFFFF);
        CreditEvent saved = repository.appendEvent(new CreditEvent(
                null, eventNo, teacherId, eventType, sourceNo, delta, occurredAt));
        // T067：每次积分变动留痕（含事件类型/来源/增减分值）
        if (auditListener != null) {
            auditListener.creditAppended(saved);
        }
        return saved;
    }

    /**
     * 按时间点回放分值：从 {@code at} 之前最近快照起，累加其后事件 delta。
     *
     * @param teacherId 教师 id
     * @param at        目标时点（含）
     * @return 该时点分值（无快照无事件 = 0）
     */
    public int replayScoreAt(long teacherId, Instant at) {
        AtomicLong score = new AtomicLong(
                repository.findLatestSnapshot(teacherId, at)
                        .map(CreditSnapshot::score)
                        .orElse(0));
        Instant snapshotAt = repository.findLatestSnapshot(teacherId, at)
                .map(CreditSnapshot::snapshotAt)
                .orElse(Instant.EPOCH);
        List<CreditEvent> events = repository.findEventsByTeacher(teacherId, snapshotAt, at);
        events.forEach(event -> score.addAndGet(event.delta()));
        return (int) Math.max(0, score.get());
    }

    /**
     * 生成周期快照：{@code snapshot_at} 固定取次月 1 日 00:00:00Z（档位变更次月生效）。
     *
     * @param teacherId 教师 id
     * @param now       当前时间（用于推算次月 1 日）
     * @return 已落库快照
     */
    public CreditSnapshot generateSnapshot(long teacherId, Instant now) {
        Instant nextMonthStart = ZonedDateTime.ofInstant(now, ZoneOffset.UTC)
                .plusMonths(1)
                .withDayOfMonth(1)
                .truncatedTo(ChronoUnit.DAYS)
                .toInstant();
        int score = replayScoreAt(teacherId, now);
        return repository.saveSnapshot(new CreditSnapshot(
                null, teacherId, nextMonthStart, score,
                DEFAULT_EXPOSURE_QUOTA, DEFAULT_PRIORITY_LEVEL, DEFAULT_FEE_TIER));
    }
}
