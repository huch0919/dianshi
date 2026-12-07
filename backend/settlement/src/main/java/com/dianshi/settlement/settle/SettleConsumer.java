package com.dianshi.settlement.settle;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.settlement.audit.SettlementAuditListener;
import com.dianshi.settlement.ledger.LedgerEntry;
import com.dianshi.settlement.ledger.LedgerRepository;
import com.dianshi.settlement.reconcile.ReconcileBatchRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 结算消费端（T058）：消费 LESSON_CONFIRMED（topic lesson-confirmed），按课次生成
 * 教师收入与平台服务费两条台账流水，并发布 SETTLE_COMPLETED 由 booking 推进状态（T097）。
 * <ul>
 *   <li>结算额 = {@code unit_price − round(unit_price × fee_bps / 10000)}，服务费为差额；</li>
 *   <li>只写 settlement_ledger，<b>不更新 lesson.status / order.status</b>；</li>
 *   <li>幂等：LESSON_SETTLE {@code {orderNo}:settle:{lessonNo}}、PLATFORM_FEE
 *       {@code {orderNo}:fee:{lessonNo}} 两条 uk_idem + uk_lesson_entry，重复投递只生效一次；</li>
 *   <li>结算与审计、事件发布：台账落库成功后写 audit_log 并发 SETTLE_COMPLETED。</li>
 * </ul>
 */
@Service
public class SettleConsumer {

    private static final Logger log = LoggerFactory.getLogger(SettleConsumer.class);
    private static final String SETTLE_COMPLETED = "SETTLE_COMPLETED";

    private final LedgerRepository ledgerRepository;
    private final OutboxPublisher outboxPublisher;
    private final SettlementAuditListener auditListener;
    private final ReconcileBatchRepository reconcileRepository;
    private final TransactionTemplate transactionTemplate;

    public SettleConsumer(LedgerRepository ledgerRepository,
                          OutboxPublisher outboxPublisher,
                          SettlementAuditListener auditListener,
                          ReconcileBatchRepository reconcileRepository,
                          @Qualifier("settlementTransactionTemplate") TransactionTemplate transactionTemplate) {
        this.ledgerRepository = ledgerRepository;
        this.outboxPublisher = outboxPublisher;
        this.auditListener = auditListener;
        this.reconcileRepository = reconcileRepository;
        this.transactionTemplate = transactionTemplate;
    }

    /** 处理 LESSON_CONFIRMED 事件载荷；字段缺失抛异常交由 MQ 重投。 */
    public void onLessonConfirmed(JsonNode payload) {
        if (reconcileRepository.hasDiff(java.time.LocalDate.now(java.time.ZoneOffset.UTC))) {
            throw new BusinessException(ErrorCode.CONFLICT, "当日对账差异未消除，结算已阻断");
        }
        String orderNo = text(payload, "orderNo");
        String lessonNo = text(payload, "lessonNo");
        long unitPrice = positive(payload, "unitPrice");
        int feeBps = (int) positive(payload, "platformFeeBps");

        long fee = Math.round(unitPrice * feeBps / 10000.0);
        long net = unitPrice - fee;
        if (net <= 0) {
            throw new BusinessException(ErrorCode.CONFLICT,
                    "结算额非正（unitPrice=" + unitPrice + ", feeBps=" + feeBps + "）");
        }

        boolean newlySettled = Boolean.TRUE.equals(transactionTemplate.execute(status -> {
            if (ledgerRepository.findByIdemKey(SettleIdempotency.settleKey(orderNo, lessonNo)).isPresent()) {
                return false;
            }
            ledgerRepository.insert(new LedgerEntry(nextLedgerNo("LS"), orderNo, lessonNo,
                    "LESSON_SETTLE", 1, net, feeBps, "TEACHER", null,
                    SettleIdempotency.settleKey(orderNo, lessonNo), Instant.now()));
            if (ledgerRepository.findByIdemKey(SettleIdempotency.platformFeeKey(orderNo, lessonNo)).isEmpty()) {
                ledgerRepository.insert(new LedgerEntry(nextLedgerNo("PF"), orderNo, lessonNo,
                        "PLATFORM_FEE", 1, fee, feeBps, "PLATFORM", null,
                        SettleIdempotency.platformFeeKey(orderNo, lessonNo), Instant.now()));
            }
            return true;
        }));

        if (!newlySettled) {
            log.info("课次已结算，跳过重复事件 orderNo={} lessonNo={}", orderNo, lessonNo);
            return;
        }
        auditListener.settleRecorded(orderNo, lessonNo, net, fee, feeBps);
        outboxPublisher.publish(SETTLE_COMPLETED, lessonNo, completedPayload(orderNo, lessonNo, net, fee));
    }

    private Map<String, Object> completedPayload(String orderNo, String lessonNo, long net, long fee) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", SETTLE_COMPLETED);
        payload.put("orderNo", orderNo);
        payload.put("lessonNo", lessonNo);
        payload.put("netAmount", net);
        payload.put("platformFee", fee);
        payload.put("occurredAt", Instant.now().toString());
        return payload;
    }

    private static String text(JsonNode payload, String field) {
        String value = payload.path(field).asText(null);
        if (value == null || value.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "结算事件缺少字段：" + field);
        }
        return value;
    }

    private static long positive(JsonNode payload, String field) {
        long value = payload.path(field).asLong(0);
        if (value <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "结算事件字段非正：" + field);
        }
        return value;
    }

    private static String nextLedgerNo(String prefix) {
        return prefix + System.currentTimeMillis()
                + String.format("%06d", java.util.concurrent.ThreadLocalRandom.current().nextInt(1_000_000));
    }
}
