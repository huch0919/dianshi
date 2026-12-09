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
import com.dianshi.safety.trip.TripPointRepository;

/**
 * 安全数据保留期任务（T076，risk S4；002 移动端 T066 扩展 trip_point）：
 * 求助/打卡记录与行程位置点均不可删除，90 天后仅清理坐标，摘要与元数据永久保留。
 * <p>
 * 调度：每日 03:30 UTC（避开结算与快照任务）。
 */
@Component
public class RetentionJob {

    private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

    private final SafetyEventRepository repository;
    private final TripPointRepository tripPointRepository;
    private final SafetyAuditListener auditListener;
    private final Duration retention;

    public RetentionJob(SafetyEventRepository repository,
                        TripPointRepository tripPointRepository,
                        SafetyAuditListener auditListener,
                        @Value("${dianshi.safety.coordinate-retention-days:90}") long retentionDays) {
        this.repository = repository;
        this.tripPointRepository = tripPointRepository;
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
     * 清理 {@code now − 保留期} 之前的坐标（safety_event 与 trip_point 同一保留期口径）。
     *
     * @param now 当前时间
     * @return 清理的安全事件条数（摘要保留）
     */
    public int purge(Instant now) {
        Instant cutoff = now.minus(retention);
        int cleared = repository.purgeCoordinatesBefore(cutoff);
        int tripCleared = tripPointRepository.purgeCoordinatesBefore(cutoff);
        if (tripCleared > 0) {
            log.info("trip_point coordinates purged: {}", tripCleared);
        }
        auditListener.coordinatesPurged(cleared, cutoff);
        return cleared;
    }
}
