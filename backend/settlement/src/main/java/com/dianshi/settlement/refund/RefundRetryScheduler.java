package com.dianshi.settlement.refund;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.settlement.port.CompensationTodoPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 退款失败重试与人工补偿（T112，data-model §12）。
 * <ul>
 *   <li>按 {@code next_retry_at} 退避扫描 FAILED 退款单（manual_required=0），发起重试并
 *       retry_count+1、状态回到 PROCESSING；</li>
 *   <li>连续失败达阈值（默认 3 次）置 {@code manual_required=1} 并通过补偿端口生成
 *       {@code ops_case(type=REFUND_COMPENSATION)}（带 SLA 截止时间），不允许静默终止；</li>
 *   <li>重试期间订单保持 REFUNDING：本任务不修改任何订单状态。</li>
 * </ul>
 */
@Component
public class RefundRetryScheduler {

    private static final Logger log = LoggerFactory.getLogger(RefundRetryScheduler.class);

    private final RefundRecordRepository refundRepository;
    private final OutboxPublisher outboxPublisher;
    private final CompensationTodoPort compensationTodoPort;
    private final int maxAttempts;
    private final long retryBackoffSeconds;
    private final boolean enabled;

    public RefundRetryScheduler(RefundRecordRepository refundRepository,
                                OutboxPublisher outboxPublisher,
                                CompensationTodoPort compensationTodoPort,
                                @Value("${dianshi.refund.max-attempts:3}") int maxAttempts,
                                @Value("${dianshi.refund.retry-backoff-seconds:120}") long retryBackoffSeconds,
                                @Value("${dianshi.refund.retry-enabled:true}") boolean enabled) {
        this.refundRepository = refundRepository;
        this.outboxPublisher = outboxPublisher;
        this.compensationTodoPort = compensationTodoPort;
        this.maxAttempts = maxAttempts;
        this.retryBackoffSeconds = retryBackoffSeconds;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${dianshi.refund.retry-interval-ms:60000}")
    public void scheduled() {
        if (!enabled) {
            return;
        }
        int retried = retryDue(Instant.now());
        if (retried > 0) {
            log.info("退款失败重试扫描完成，本次发起重试={}", retried);
        }
    }

    /** 扫描并处理到期待重试的退款单，返回发起重试数。 */
    public int retryDue(Instant now) {
        List<RefundRecord> due = refundRepository.findDueRetries(now, 100);
        int retried = 0;
        for (RefundRecord record : due) {
            if (record.retryCount() + 1 >= maxAttempts) {
                String caseNo = compensationTodoPort.openRefundCompensation(record.refundNo(), record.failCode());
                refundRepository.markManual(record.id(), caseNo);
                log.error("退款连续失败达阈值，转人工补偿 refundNo={} retry={} caseNo={}",
                        record.refundNo(), record.retryCount(), caseNo);
                continue;
            }
            if (refundRepository.beginRetry(record.id()) > 0) {
                outboxPublisher.publish("REFUND_RETRY_REQUESTED", record.refundNo(),
                        retryPayload(record, now.plus(Duration.ofSeconds(retryBackoffSeconds))));
                retried++;
            }
        }
        return retried;
    }

    private Map<String, Object> retryPayload(RefundRecord record, Instant nextRetryAt) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "REFUND_RETRY_REQUESTED");
        payload.put("refundNo", record.refundNo());
        payload.put("orderNo", record.orderNo());
        payload.put("trialNo", record.trialNo());
        payload.put("amountCents", record.amount());
        payload.put("attempt", record.retryCount() + 1);
        payload.put("nextRetryAt", nextRetryAt.toString());
        return payload;
    }
}
