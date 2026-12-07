package com.dianshi.settlement.reconcile;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;

import com.dianshi.settlement.audit.SettlementAuditListener;
import com.dianshi.settlement.port.CompensationTodoPort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 日对账（T060，data-model §12、SC-009）：托管入账 = 已结算 + 已退款 + 余额。
 * <ul>
 *   <li>期望金额 = 台账 ESCROW_IN 累计（资金事实）；实际金额 = 托管账户 total_in 累计（账面）；</li>
 *   <li>差额非零写 {@code reconcile_batch.status=DIFF} 并审计留痕（RECONCILE_DIFF）；</li>
 *   <li>DIFF 存在的业务日，{@code SettleConsumer} 拒绝新结算（阻断当日结算并告警）。</li>
 * </ul>
 * 批次日默认取昨日（UTC）；运维可手动调用 {@code runFor(LocalDate)} 重跑指定日。
 */
@Component
public class DailyReconcileJob {

    private static final Logger log = LoggerFactory.getLogger(DailyReconcileJob.class);

    private final ReconcileBatchRepository batchRepository;
    private final SettlementAuditListener auditListener;
    private final CompensationTodoPort compensationTodoPort;
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    public DailyReconcileJob(ReconcileBatchRepository batchRepository,
                             SettlementAuditListener auditListener,
                             CompensationTodoPort compensationTodoPort,
                             ObjectMapper objectMapper,
                             @Value("${dianshi.reconcile.enabled:true}") boolean enabled) {
        this.batchRepository = batchRepository;
        this.auditListener = auditListener;
        this.compensationTodoPort = compensationTodoPort;
        this.objectMapper = objectMapper;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${dianshi.reconcile.cron:0 0 2 * * *}", zone = "UTC")
    public void scheduled() {
        if (!enabled) {
            return;
        }
        runFor(LocalDate.now(ZoneOffset.UTC).minusDays(1));
    }

    /** 对指定业务日执行对账；返回批次结果（重复执行覆盖同日批次）。 */
    public ReconcileResult runFor(LocalDate bizDate) {
        long expected = batchRepository.sumLedgerIn();
        long actual = batchRepository.sumAccountIn();
        long diff = expected - actual;
        String status = diff == 0 ? "OK" : "DIFF";
        String batchNo = "RC" + bizDate.toString().replace("-", "");
        String detailJson = detail(batchRepository.sumLedgerOut(), batchRepository.sumAccountOut());
        batchRepository.upsert(batchNo, bizDate, expected, actual, diff, status, detailJson);
        if (diff != 0) {
            log.error("日对账差异 batchNo={} expected={} actual={} diff={}", batchNo, expected, actual, diff);
            auditListener.reconcileDiff(batchNo, expected, actual, diff);
            openCompensationCase(batchNo);
        }
        return new ReconcileResult(batchNo, expected, actual, diff, status);
    }

    /** 对账差异自动补建人工补偿工单（T112）；同一批次未关闭工单由运营侧幂等复用。 */
    private void openCompensationCase(String batchNo) {
        try {
            String caseNo = compensationTodoPort.openRefundCompensation(batchNo, "RECONCILE_DIFF");
            log.error("日对账差异已生成补偿工单 batchNo={} caseNo={}", batchNo, caseNo);
        } catch (RuntimeException ex) {
            // 工单创建失败不阻断对账落库与结算阻断（审计/告警已留痕），由运维补偿
            log.warn("日对账差异补偿工单创建失败（不阻断对账）batchNo={}", batchNo, ex);
        }
    }

    private String detail(long ledgerOut, long accountOut) {
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("ledgerOut", ledgerOut);
        detail.put("accountSettledAndRefunded", accountOut);
        try {
            return objectMapper.writeValueAsString(detail);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("对账明细序列化失败", ex);
        }
    }

    /** 对账结果。 */
    public record ReconcileResult(String batchNo, long expectedAmount, long actualAmount,
                                  long diffAmount, String status) {
    }
}
