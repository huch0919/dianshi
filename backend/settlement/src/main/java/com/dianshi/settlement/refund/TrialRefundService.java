package com.dianshi.settlement.refund;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Service;

/**
 * 试课退款受理（T049，首课不满意全额退款，无需任何举证材料）。
 * 以 trialNo:refund 为幂等键创建 refund_record（状态 PROCESSING），实际退款结果由
 * 托管方 refund-callback 异步驱动（T100 完成终态推进）。
 */
@Service
public class TrialRefundService {

    public static final String PROCESSING = "PROCESSING";
    private static final String IDEM_SUFFIX = ":refund";

    private final RefundRecordRepository refundRepository;

    public TrialRefundService(RefundRecordRepository refundRepository) {
        this.refundRepository = refundRepository;
    }

    /**
     * 受理试课退款：无需举证材料，直接登记 PROCESSING 退款单并返回受理回执。
     * 同 trialNo 重复申请返回既有退款单（uk_idem），不产生第二条 refund_record。
     */
    public RefundTicket applyTrialRefund(String trialNo, long amountCents, String reasonCode) {
        String idemKey = trialNo + IDEM_SUFFIX;
        Optional<RefundRecord> existing = refundRepository.findByIdemKey(idemKey);
        if (existing.isPresent()) {
            RefundRecord record = existing.get();
            return new RefundTicket(record.refundNo(), record.amount(), record.status());
        }
        String refundNo = nextRefundNo();
        refundRepository.insert(new RefundRecord(
                null, refundNo, null, trialNo, null, amountCents, reasonCode,
                PROCESSING, null, idemKey, 0, null, null, false, null, Instant.now()));
        return new RefundTicket(refundNo, amountCents, PROCESSING);
    }

    /** 退款单业务编号：RF + UTC 纪元毫秒 + 6 位随机（uk_refund_no 兜底）。 */
    private String nextRefundNo() {
        return "RF" + System.currentTimeMillis()
                + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
    }

    /**
     * 退款受理回执（与 SettlementPort.RefundTicket 同构，避免 refund 包反向依赖 port 包）。
     */
    public record RefundTicket(String refundNo, long amount, String status) {
    }
}
