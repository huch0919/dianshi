package com.dianshi.settlement.refund;

import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.stereotype.Service;

/**
 * 未消课部分退款受理（T061 settlement 半，data-model §12）。
 * <ul>
 *   <li>可退金额由 booking 按订单快照计算（剩余课时 × unit_price，待仲裁课次金额不返还）
 *       经 SettlementPort 传入，本服务不读业务库；</li>
 *   <li>幂等键 {@code orderNo:refund}（uk_idem）：重复申请返回既有退款单，不产生第二条记录；</li>
 *   <li>登记状态 PROCESSING，最终 DONE/FAILED 由托管方 refund-callback 驱动（T100）；
 *       本服务<b>不直接修改 order.status</b>，订单状态由 booking 消费退款事件推进（T098）。</li>
 * </ul>
 */
@Service
public class PartialRefundService {

    static final String PROCESSING = "PROCESSING";
    private static final String IDEM_SUFFIX = ":refund";

    private final RefundRecordRepository refundRepository;

    public PartialRefundService(RefundRecordRepository refundRepository) {
        this.refundRepository = refundRepository;
    }

    /** 受理未消课部分退款申请，返回受理回执（PROCESSING）。 */
    public TrialRefundService.RefundTicket applyPartialRefund(String orderNo, long amountCents, String reasonCode) {
        if (orderNo == null || orderNo.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少订单号");
        }
        if (amountCents <= 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "无未消课可退金额：" + amountCents);
        }
        String idemKey = orderNo + IDEM_SUFFIX;
        Optional<RefundRecord> existing = refundRepository.findByIdemKey(idemKey);
        if (existing.isPresent()) {
            RefundRecord record = existing.get();
            return new TrialRefundService.RefundTicket(record.refundNo(), record.amount(), record.status());
        }
        String refundNo = nextRefundNo();
        refundRepository.insert(new RefundRecord(
                null, refundNo, orderNo, null, null, amountCents, reasonCode,
                PROCESSING, null, idemKey, 0, null, null, false, null, Instant.now()));
        return new TrialRefundService.RefundTicket(refundNo, amountCents, PROCESSING);
    }

    /** 退款单业务编号：RF + UTC 纪元毫秒 + 6 位随机（uk_refund_no 兜底）。 */
    private String nextRefundNo() {
        return "RF" + System.currentTimeMillis()
                + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
    }
}
