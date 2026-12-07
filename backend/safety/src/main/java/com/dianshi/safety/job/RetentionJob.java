package com.dianshi.safety.job;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.dianshi.safety.audit.SafetyAuditListener;
import com.dianshi.safety.domain.SafetyEventRepository;

/**
 * 安全数据保留期任务（T076，risk S4）：
 * 求助/打卡记录不可删除，90 天后仅清理触发坐标，事件摘要与状态永久保留。
 * <p>
 * 调度：每日 03:30 UTC（避开结算与快照任务）。
 */
@Component
public class RetentionJob {

    private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

    private final SafetyEventRepository repository;
    private final SafetyAuditListener auditListener;
    private final Duration retention;

    public RetentionJob(SafetyEventRepository repository,
                        SafetyAuditListener auditListener,
                        @Value("${dianshi.safety.coordinate-retention-days:90}") long retentionDays) {
        this.repository = repository;
        this.auditListener = auditListener;
        this.retention = Duration.ofDays(retentionDays);
    }

    /** 每日保留期清理。 */
    @Scheduled(cron = "0 30 3 * * *", zone = "UTC")
    public void purgeExpiredCoordinates() {
        int cleared = purge(Instant.now());
        log.info("safety coordinates purged: {}", cleared);
    }

    /**
     * 清理 {@code now − 保留期} 之前的坐标。
     *
     * @param now 当前时间
     * @return 清理的事件条数（摘要保留）
     */
    public int purge(Instant now) {
        Instant cutoff = now.minus(retention);
        int cleared = repository.purgeCoordinatesBefore(cutoff);
        auditListener.coordinatesPurged(cleared, cutoff);
        return cleared;
    }
}
