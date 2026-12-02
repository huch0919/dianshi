package com.dianshi.settlement.escrow;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.settlement.ledger.LedgerEntry;
import com.dianshi.settlement.ledger.LedgerRepository;

/**
 * 托管入账服务（T048）：托管回调 DEPOSIT+SUCCESS → 台账 + 托管账户原子推进 → outbox 事件。
 * 先台账后账户、事务由 TransactionTemplate 包裹；台账 uk_idem（escrowTxnNo:DEPOSIT）兜底幂等。
 */
@Service
public class EscrowService {

    private static final String DEPOSIT_EVENT_TYPE = "SETTLE_ESCROW_DEPOSITED";

    private final EscrowAccountRepository accountRepository;
    private final LedgerRepository ledgerRepository;
    private final EscrowCallbackRepository callbackRepository;
    private final OutboxPublisher outboxPublisher;
    private final TransactionTemplate transactionTemplate;
    private final AtomicLong ledgerSequence = new AtomicLong();

    public EscrowService(EscrowAccountRepository accountRepository,
                         LedgerRepository ledgerRepository,
                         EscrowCallbackRepository callbackRepository,
                         OutboxPublisher outboxPublisher,
                         @Qualifier("settlementTransactionTemplate") TransactionTemplate transactionTemplate) {
        this.accountRepository = accountRepository;
        this.ledgerRepository = ledgerRepository;
        this.callbackRepository = callbackRepository;
        this.outboxPublisher = outboxPublisher;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * 订单创建时开立托管账户（幂等建账）：同 orderNo 重复调用返回既有账户 id。
     *
     * @return 托管账户 id
     */
    public long openEscrowAccount(String orderNo, long expectedTotalCents) {
        return accountRepository.insertReturningId(orderNo, expectedTotalCents);
    }

    /**
     * 托管入账回调处理：金额与建账期望总额一致才入账；结果登记到 escrow_callback.process_status。
     * 只登记不抛业务异常（契约：记账失败仍 200 让托管方停止重推）。
     */
    public void applyDeposit(EscrowCallbackRequest callback) {
        String escrowTxnNo = callback.escrowTxnNo();
        String orderNo = callback.orderNo();
        if (!"SUCCESS".equals(callback.status())) {
            // DEPOSIT+FAILED：登记失败结果，不入账
            callbackRepository.markProcessStatus(escrowTxnNo, "DEPOSIT", "FAILED");
            return;
        }
        EscrowAccount account = accountRepository.findByOrderNo(orderNo).orElse(null);
        if (account == null) {
            // 订单未建账（booking 尚未调用 SettlementPort.openEscrowAccount）：不入账，登记失败
            callbackRepository.markProcessStatus(escrowTxnNo, "DEPOSIT", "FAILED");
            return;
        }
        if (account.expectedTotalCents() != callback.amountCents()) {
            // 回调金额与建账期望总额不一致（T099 验收）：不入账，登记失败
            callbackRepository.markProcessStatus(escrowTxnNo, "DEPOSIT", "FAILED");
            return;
        }
        try {
            // 先台账后账户，事务包裹：账户推进失败（0 行）抛 CONFLICT 回滚台账
            transactionTemplate.executeWithoutResult(status -> {
                ledgerRepository.insert(new LedgerEntry(
                        nextLedgerNo(), orderNo, null, "ESCROW_IN", 1,
                        callback.amountCents(), null, "ESCROW", escrowTxnNo,
                        escrowTxnNo + ":DEPOSIT", callback.occurredAt()));
                int updated = accountRepository.applyDeposit(orderNo, callback.amountCents());
                if (updated == 0) {
                    throw new BusinessException(ErrorCode.CONFLICT, "托管账户不可入账：" + orderNo);
                }
            });
        } catch (DuplicateKeyException ex) {
            // uk_idem 兜底：并发重复推送时台账已存在，视为已处理
            callbackRepository.markProcessStatus(escrowTxnNo, "DEPOSIT", "APPLIED");
            return;
        }
        callbackRepository.markProcessStatus(escrowTxnNo, "DEPOSIT", "APPLIED");
        // booking 侧监听本事件推进 IN_ESCROW（由 booking 模块实现）
        outboxPublisher.publish(DEPOSIT_EVENT_TYPE, orderNo, depositEventPayload(callback));
    }

    private Map<String, Object> depositEventPayload(EscrowCallbackRequest callback) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", DEPOSIT_EVENT_TYPE);
        payload.put("orderNo", callback.orderNo());
        payload.put("escrowTxnNo", callback.escrowTxnNo());
        payload.put("amountCents", callback.amountCents());
        return payload;
    }

    /** 台账业务编号：LG + UTC 纪元毫秒 + 6 位随机（uk_ledger_no 兜底）。 */
    private String nextLedgerNo() {
        return "LG" + System.currentTimeMillis()
                + String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000))
                + ledgerSequence.incrementAndGet();
    }
}
