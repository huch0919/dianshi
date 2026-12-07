package com.dianshi.ops.dispute;

import java.time.Instant;
import java.util.List;

import com.dianshi.common.audit.AuditLogWriter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 争议超时裁决任务（T085，plan「待定参数·仲裁」）。
 * <ul>
 *   <li>{@code decide_deadline} 逾期（7 个工作日）后自动按「退款家长、教师不结算」处理；</li>
 *   <li>每次裁决写 {@code audit_log}（action=DISPUTE_TIMEOUT_DECIDED），留痕不可删；</li>
 *   <li>调度：每日 02:45 UTC。</li>
 * </ul>
 */
@Component
public class DisputeTimeoutJob {

    /** 超时裁决结果码：退款家长、教师不结算。 */
    public static final String DECISION_TIMEOUT_REFUND_GUARDIAN = "TIMEOUT_REFUND_GUARDIAN";

    private static final Logger log = LoggerFactory.getLogger(DisputeTimeoutJob.class);
    private static final long SYSTEM_ACCOUNT = 0L;
    private static final String SYSTEM_ROLE = "SYSTEM";

    private final DisputeRepository repository;
    private final DisputeSettlementPort settlementPort;
    private final AuditLogWriter auditLogWriter;
    private final ObjectMapper objectMapper;

    public DisputeTimeoutJob(DisputeRepository repository,
                             DisputeSettlementPort settlementPort,
                             AuditLogWriter auditLogWriter,
                             ObjectMapper objectMapper) {
        this.repository = repository;
        this.settlementPort = settlementPort;
        this.auditLogWriter = auditLogWriter;
        this.objectMapper = objectMapper;
    }

    /** 每日扫描逾期争议。 */
    @Scheduled(cron = "0 45 2 * * *", zone = "UTC")
    public void scan() {
        int decided = run(Instant.now());
        log.info("dispute timeout decided: {}", decided);
    }

    /**
     * 执行一次超时裁决。
     *
     * @param now 当前时间
     * @return 本次裁决的争议数
     */
    public int run(Instant now) {
        List<Dispute> overdue = repository.findOverdue(now);
        int decided = 0;
        for (Dispute dispute : overdue) {
            try {
                settlementPort.refundGuardian(dispute.disputeNo(), dispute.orderNo());
                settlementPort.skipTeacherSettlement(dispute.disputeNo(), dispute.orderNo());
                repository.markTimedOut(dispute.disputeNo(), now, DECISION_TIMEOUT_REFUND_GUARDIAN);
                appendAudit(dispute, now);
                decided++;
            } catch (RuntimeException failure) {
                // 单条失败不阻断批次，留日志待运维补偿
                log.warn("dispute timeout failed: disputeNo={}", dispute.disputeNo(), failure);
            }
        }
        return decided;
    }

    private void appendAudit(Dispute dispute, Instant now) {
        try {
            String after = objectMapper.writeValueAsString(java.util.Map.of(
                    "disputeNo", dispute.disputeNo(),
                    "orderNo", dispute.orderNo(),
                    "decisionCode", DECISION_TIMEOUT_REFUND_GUARDIAN,
                    "decidedAt", now.toString()));
            auditLogWriter.append(SYSTEM_ACCOUNT, SYSTEM_ROLE, "DISPUTE_TIMEOUT_DECIDED",
                    dispute.disputeNo(), null, after, "7 个工作日未裁决，自动退款家长且教师不结算");
        } catch (JsonProcessingException | RuntimeException failure) {
            log.warn("dispute timeout audit failed: disputeNo={}", dispute.disputeNo(), failure);
        }
    }
}
