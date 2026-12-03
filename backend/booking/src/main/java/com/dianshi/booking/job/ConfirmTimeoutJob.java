package com.dianshi.booking.job;

import java.time.Instant;
import java.util.List;

import com.dianshi.booking.domain.Lesson;
import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.statemachine.LessonStates;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 消课确认超时扫描（T059）：confirm_deadline 已过仍 PENDING_CONFIRM 的课次转 PENDING_ARBITRATION。
 * <p>
 * 开关 {@code dianshi.lesson.confirm-timeout-enabled}（默认开启），间隔
 * {@code dianshi.lesson.confirm-timeout-interval-ms}（默认 60s），模式照 catalog VerifyExpiryJob；
 * 运维仍可手动调用 {@code arbitrateOverdue(Instant)}。
 * <p>
 * <b>既不结算也不退款</b>：本任务只推进课次状态，不产生任何结算流水/退款申请（无 outbox 发布），
 * 资金处置等待 M7 仲裁裁定（裁定结算或裁定退款由后续任务落地）；0 行（并发已推进）跳过。
 */
@Component
public class ConfirmTimeoutJob {

    private static final Logger log = LoggerFactory.getLogger(ConfirmTimeoutJob.class);

    private final LessonRepository lessonRepository;
    private final boolean scanEnabled;

    public ConfirmTimeoutJob(LessonRepository lessonRepository,
                             @Value("${dianshi.lesson.confirm-timeout-enabled:true}") boolean scanEnabled) {
        this.lessonRepository = lessonRepository;
        this.scanEnabled = scanEnabled;
    }

    @Scheduled(fixedDelayString = "${dianshi.lesson.confirm-timeout-interval-ms:60000}")
    public void scheduledScan() {
        if (!scanEnabled) {
            return;
        }
        int arbitrated = arbitrateOverdue(Instant.now());
        if (arbitrated > 0) {
            log.info("消课确认超时扫描完成，本次转仲裁课次数={}", arbitrated);
        }
    }

    /** 把 confirm_deadline 已过的 PENDING_CONFIRM 课次逐个转 PENDING_ARBITRATION，返回本次推进数。 */
    public int arbitrateOverdue(Instant now) {
        List<Lesson> overdue = lessonRepository.listByStatusDeadlineBefore(LessonStates.PENDING_CONFIRM, now);
        int moved = 0;
        for (Lesson lesson : overdue) {
            if (lessonRepository.updateStatus(lesson.lessonNo(),
                    LessonStates.PENDING_CONFIRM, LessonStates.PENDING_ARBITRATION) > 0) {
                moved++;
            } else {
                log.warn("课次状态已被并发推进，跳过转仲裁 lessonNo={}", lesson.lessonNo());
            }
        }
        return moved;
    }
}
