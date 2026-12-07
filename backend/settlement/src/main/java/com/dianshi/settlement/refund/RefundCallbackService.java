package com.dianshi.settlement.refund;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.settlement.escrow.EscrowCallbackRepository;
import com.dianshi.settlement.escrow.EscrowCallbackRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 退款结果回调处理（T100，契约 internal-escrow-api.yaml refund-callback）。
 * <ul>
 *   <li>REFUND + SUCCESS：金额与退款单一致才推进 {@code refund_record=DONE}，记录托管方流水并发布
 *       REFUND_COMPLETED（booking 侧推进订单 REFUNDED，T098）；</li>
 *   <li>REFUND + FAILED：{@code refund_record=FAILED} 且必须写 {@code fail_code} 与 {@code next_retry_at}
 *       （进入自动重试，不允许静默终止），等待 {@link RefundRetryScheduler} 退避重试；</li>
 *   <li>重复回调：escrow_callback 的 uk_escrow_txn 在入口拦截（duplicate=true），同一 escrowTxnNo 只生效一次。</li>
 * </ul>
 */
@Service
public class RefundCallbackService {

    private static final Logger log = LoggerFactory.getLogger(RefundCallbackService.class);
    private static final String REFUND_IDEM_SUFFIX = ":refund";
    private static final long FIRST_RETRY_DELAY_SECONDS = 60L;

    private final RefundRecordRepository refundRepository;
    private final EscrowCallbackRepository callbackRepository;
    private final OutboxPublisher outboxPublisher;

    public RefundCallbackService(RefundRecordRepository refundRepository,
                                 EscrowCallbackRepository callbackRepository,
                                 OutboxPublisher outboxPublisher) {
        this.refundRepository = refundRepository;
        this.callbackRepository = callbackRepository;
        this.outboxPublisher = outboxPublisher;
    }

    /** 处理托管方退款结果（成功或失败）。 */
    public void onResult(EscrowCallbackRequest request) {
        if ("SUCCESS".equals(request.status())) {
            complete(request);
        } else {
            fail(request);
        }
    }

    private void complete(EscrowCallbackRequest request) {
        // 试课退款无订单，托管方回执引用可能落在 trial_no；订单退款落在 order_no
        Optional<RefundRecord> match =
                refundRepository.findByIdempotentLookup(request.orderNo(), request.orderNo());
        if (match.isEmpty()) {
            refundRepository.markFailed(request.orderNo() + REFUND_IDEM_SUFFIX, "AMOUNT_MISMATCH");
            callbackRepository.markProcessStatus(request.escrowTxnNo(), "REFUND", "FAILED");
            publishFailed(null, request.orderNo(), null, "AMOUNT_MISMATCH");
            return;
        }
        RefundRecord refund = match.get();
        if (refund.amount() != request.amountCents()) {
            refundRepository.markFailed(refund.idemKey(), "AMOUNT_MISMATCH");
            callbackRepository.markProcessStatus(request.escrowTxnNo(), "REFUND", "FAILED");
            publishFailed(refund, "AMOUNT_MISMATCH");
            return;
        }
        int updated = refundRepository.markDone(refund.idemKey(), request.escrowTxnNo());
        if (updated > 0) {
            outboxPublisher.publish("REFUND_COMPLETED", refund.refundNo(), completedPayload(refund));
        } else {
            log.info("退款单已终态，跳过重复完成事件 refundNo={} escrowTxnNo={}",
                    refund.refundNo(), request.escrowTxnNo());
        }
        callbackRepository.markProcessStatus(request.escrowTxnNo(), "REFUND", "APPLIED");
    }

    private void fail(EscrowCallbackRequest request) {
        String failCode = request.failureCode() == null ? "ESCROW_REFUND_FAILED" : request.failureCode();
        Optional<RefundRecord> match =
                refundRepository.findByIdempotentLookup(request.orderNo(), request.orderNo());
        if (match.isEmpty()) {
            log.warn("退款失败回调无匹配退款单，按无主退款登记 orderNo={} escrowTxnNo={}",
                    request.orderNo(), request.escrowTxnNo());
            refundRepository.markFailed(request.orderNo() + REFUND_IDEM_SUFFIX, failCode);
            callbackRepository.markProcessStatus(request.escrowTxnNo(), "REFUND", "FAILED");
            publishFailed(null, request.orderNo(), null, failCode);
            return;
        }
        RefundRecord refund = match.get();
        Instant nextRetryAt = Instant.now().plusSeconds(FIRST_RETRY_DELAY_SECONDS);
        refundRepository.markFailedWithRetry(refund.idemKey(), failCode, nextRetryAt);
        callbackRepository.markProcessStatus(request.escrowTxnNo(), "REFUND", "FAILED");
        // T061/T098：失败发布 RefundFailed，booking 保持 REFUNDING 并记录失败原因
        publishFailed(refund, failCode);
        log.warn("退款失败已登记，进入自动重试 refundNo={} failCode={} nextRetryAt={}",
                refund.refundNo(), failCode, nextRetryAt);
    }

    private void publishFailed(RefundRecord refund, String failCode) {
        publishFailed(refund, refund == null ? null : refund.orderNo(),
                refund == null ? null : refund.trialNo(), failCode);
    }

    private void publishFailed(RefundRecord refund, String orderNo, String trialNo, String failCode) {
        String refundNo = refund == null ? null : refund.refundNo();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "REFUND_FAILED");
        payload.put("refundNo", refundNo);
        payload.put("orderNo", orderNo);
        payload.put("trialNo", trialNo);
        payload.put("failCode", failCode);
        String aggregateNo = refundNo != null ? refundNo : orderNo;
        if (aggregateNo != null) {
            outboxPublisher.publish("REFUND_FAILED", aggregateNo, payload);
        }
    }

    private Map<String, Object> completedPayload(RefundRecord refund) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "REFUND_COMPLETED");
        payload.put("refundNo", refund.refundNo());
        payload.put("orderNo", refund.orderNo());
        payload.put("trialNo", refund.trialNo());
        payload.put("amountCents", refund.amount());
        return payload;
    }
}
