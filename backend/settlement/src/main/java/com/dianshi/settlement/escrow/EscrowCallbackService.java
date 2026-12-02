package com.dianshi.settlement.escrow;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.settlement.refund.RefundRecord;
import com.dianshi.settlement.refund.RefundRecordRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 托管回调结果登记（T099，契约 internal-escrow-api.yaml）。
 * 只做「结果登记」不返回业务错误：记账失败内部置 FAILED 仍回 200，让托管方停止重推；
 * 重复推送（同 escrowTxnNo）返回 200 且 duplicate=true，不重复记账。
 * 幂等链：验签 nonce → escrow_callback uk_escrow_txn → settlement_ledger uk_idem。
 */
@Service
public class EscrowCallbackService {

    private static final Logger log = LoggerFactory.getLogger(EscrowCallbackService.class);
    private static final Set<String> EVENT_TYPES = Set.of("DEPOSIT", "REFUND");
    private static final Set<String> STATUSES = Set.of("SUCCESS", "FAILED");
    private static final String REFUND_IDEM_SUFFIX = ":refund";

    private final ObjectMapper objectMapper;
    private final EscrowCallbackRepository callbackRepository;
    private final EscrowService escrowService;
    private final RefundRecordRepository refundRepository;
    private final OutboxPublisher outboxPublisher;

    public EscrowCallbackService(ObjectMapper objectMapper,
                                 EscrowCallbackRepository callbackRepository,
                                 EscrowService escrowService,
                                 RefundRecordRepository refundRepository,
                                 OutboxPublisher outboxPublisher) {
        this.objectMapper = objectMapper;
        this.callbackRepository = callbackRepository;
        this.escrowService = escrowService;
        this.refundRepository = refundRepository;
        this.outboxPublisher = outboxPublisher;
    }

    /**
     * 处理回调（Controller 已完成验签）。任何可登记结果都返回 Ack（200），
     * 仅请求体解析/契约校验失败抛 400，验签失败由 Controller 短路 401。
     *
     * @param pathEventType 回调路径对应的事件类型（DEPOSIT/REFUND）
     * @param rawBody       原始请求体（签名覆盖对象，原文落库）
     */
    public EscrowCallbackAck handle(String pathEventType, String rawBody) {
        EscrowCallbackRequest request = parseAndValidate(pathEventType, rawBody);

        EscrowCallbackRecord record = new EscrowCallbackRecord(
                null,
                request.escrowTxnNo(),
                request.orderNo(),
                request.eventType(),
                request.status(),
                request.amountCents(),
                request.currency(),
                request.occurredAt(),
                rawBody,
                sha256Hex(rawBody),
                true,
                "RECEIVED",
                Instant.now());
        if (!callbackRepository.insertRaw(record)) {
            // uk_escrow_txn 冲突：重复推送，只登记不重复记账
            return EscrowCallbackAck.of(request.escrowTxnNo(), true);
        }

        if ("DEPOSIT".equals(request.eventType())) {
            escrowService.applyDeposit(request);
        } else {
            applyRefundResult(request);
        }
        return EscrowCallbackAck.of(request.escrowTxnNo(), false);
    }

    /** GET /internal/escrow/transactions/{escrowTxnNo} 回读（重放与对账补数）。 */
    public EscrowTransaction transaction(String escrowTxnNo) {
        EscrowCallbackRecord record = callbackRepository.findByTxnNo(escrowTxnNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "托管方无此流水：" + escrowTxnNo));
        return new EscrowTransaction(
                record.escrowTxnNo(),
                record.orderNo(),
                record.eventType(),
                record.status(),
                record.amountCents(),
                record.occurredAt().toString(),
                readFailureCode(record.payload()));
    }

    // ---------------------------------------------------------------- 回调分发

    private void applyRefundResult(EscrowCallbackRequest request) {
        if (!"SUCCESS".equals(request.status())) {
            // REFUND+FAILED：登记失败结果，退款单留待重试扫描推进（T100）
            callbackRepository.markProcessStatus(request.escrowTxnNo(), "REFUND", "FAILED");
            return;
        }
        // 试课退款无订单，托管方回执引用可能落在 trial_no；订单退款落在 order_no
        var match = refundRepository.findByIdempotentLookup(request.orderNo(), request.orderNo());
        if (match.isEmpty()) {
            // 无匹配退款单：仅登记回调失败（契约要求恒 200），fail_code 按 AMOUNT_MISMATCH 登记
            refundRepository.markFailed(request.orderNo() + REFUND_IDEM_SUFFIX, "AMOUNT_MISMATCH");
            callbackRepository.markProcessStatus(request.escrowTxnNo(), "REFUND", "FAILED");
            return;
        }
        RefundRecord refund = match.get();
        if (refund.amount() != request.amountCents()) {
            refundRepository.markFailed(refund.idemKey(), "AMOUNT_MISMATCH");
            callbackRepository.markProcessStatus(request.escrowTxnNo(), "REFUND", "FAILED");
            return;
        }
        int updated = refundRepository.markDone(refund.idemKey(), request.escrowTxnNo());
        if (updated > 0) {
            outboxPublisher.publish("REFUND_COMPLETED", refund.refundNo(), refundCompletedPayload(refund));
        } else {
            log.info("退款单已终态，跳过重复完成事件 refundNo={} escrowTxnNo={}",
                    refund.refundNo(), request.escrowTxnNo());
        }
        callbackRepository.markProcessStatus(request.escrowTxnNo(), "REFUND", "APPLIED");
    }

    private Map<String, Object> refundCompletedPayload(RefundRecord refund) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "REFUND_COMPLETED");
        payload.put("refundNo", refund.refundNo());
        payload.put("orderNo", refund.orderNo());
        payload.put("trialNo", refund.trialNo());
        payload.put("amountCents", refund.amount());
        return payload;
    }

    // ---------------------------------------------------------------- 解析与校验

    private EscrowCallbackRequest parseAndValidate(String pathEventType, String rawBody) {
        EscrowCallbackRequest request;
        try {
            request = objectMapper.readValue(rawBody, EscrowCallbackRequest.class);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "回调请求体无法解析");
        }
        if (request == null || isBlank(request.escrowTxnNo()) || isBlank(request.orderNo())
                || isBlank(request.eventType()) || isBlank(request.status())
                || request.amountCents() < 1 || isBlank(request.currency())
                || request.occurredAt() == null
                || !EVENT_TYPES.contains(request.eventType())
                || !STATUSES.contains(request.status())
                || !"CNY".equals(request.currency())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "回调请求字段不符合契约");
        }
        if (!pathEventType.equals(request.eventType())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "eventType 与回调路径不一致");
        }
        return request;
    }

    private String readFailureCode(String payload) {
        try {
            EscrowCallbackRequest request = objectMapper.readValue(payload, EscrowCallbackRequest.class);
            return request == null ? null : request.failureCode();
        } catch (JsonProcessingException ex) {
            log.warn("回调原文无法解析，failureCode 缺失", ex);
            return null;
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String sha256Hex(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 计算失败", ex);
        }
    }
}
