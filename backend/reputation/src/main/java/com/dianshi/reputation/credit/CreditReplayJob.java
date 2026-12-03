package com.dianshi.reputation.credit;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 积分快照周期生成任务（T070，验收：按 {@code occurred_at} 回放某日分值 = 库中当时快照值；
 * {@code UPDATE credit_event} 被拒绝——append-only）。
 * <p>
 * 调度：每月 1 日 00:05 UTC 执行（错峰避开整点结算任务），对全量教师生成上一自然月快照；
 * {@code snapshot_at} 由 {@link CreditLedger#generateSnapshot} 推算为次月 1 日 00:00:00Z
 * （档位变更只写下一自然月生效记录，回溯不生效）。
 * <p>
 * 快照落库后由调用方回写 {@code teacher.credit_score}（冗余快照，权威值在 credit_snapshot）；
 * 本任务只负责周期产出，不直接触达 catalog 仓储（模块边界）。
 */
@Component
public class CreditReplayJob {

    private static final Logger log = LoggerFactory.getLogger(CreditReplayJob.class);

    private final CreditLedger creditLedger;
    private final CreditTeacherResolver teacherResolver;

    public CreditReplayJob(CreditLedger creditLedger, CreditTeacherResolver teacherResolver) {
        this.creditLedger = creditLedger;
        this.teacherResolver = teacherResolver;
    }

    /**
     * 月度快照任务（cron 秒 分 时 日 月 周：每月 1 日 00:05 UTC）。
     */
    @Scheduled(cron = "0 5 0 1 * *", zone = "UTC")
    public void generateMonthlySnapshots() {
        Instant now = Instant.now();
        for (Long teacherId : teacherResolver.resolveActiveTeacherIds()) {
            try {
                CreditSnapshot snapshot = creditLedger.generateSnapshot(teacherId, now);
                log.info("credit snapshot generated: teacherId={}, snapshotAt={}, score={}",
                        teacherId, snapshot.snapshotAt(), snapshot.score());
            } catch (Exception failure) {
                // 单教师失败不阻断批次（其余教师继续出快照），失败留日志由运维补偿
                log.warn("credit snapshot failed: teacherId={}", teacherId, failure);
            }
        }
    }

    /**
     * 按时间点回放（供审计与对账）：任意 {@code at} 时点分值 = 最近快照 + 其后事件 delta 之和。
     */
    public int replayScoreAt(long teacherId, Instant at) {
        return creditLedger.replayScoreAt(teacherId, at);
    }

    /** 下一次快照基准时点（次月 1 日 00:00:00Z，供测试断言档位次月生效）。 */
    public static Instant nextSnapshotAt(Instant now) {
        return ZonedDateTime.ofInstant(now, ZoneId.of("UTC"))
                .plusMonths(1)
                .withDayOfMonth(1)
                .truncatedTo(ChronoUnit.DAYS)
                .toInstant();
    }
}
