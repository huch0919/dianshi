package com.dianshi.settlement.port;

import org.springframework.stereotype.Component;

import com.dianshi.settlement.escrow.EscrowService;
import com.dianshi.settlement.refund.RefundRecord;
import com.dianshi.settlement.refund.TrialRefundService;

/**
 * SettlementPort 实现：booking 经此端口与资金上下文交互（plan：booking ──► settlement(port)）。
 * 幂等承诺由 {@link EscrowService#openEscrowAccount} 与 {@link TrialRefundService#applyTrialRefund} 保证。
 */
@Component
public class SettlementPortImpl implements SettlementPort {

    private final EscrowService escrowService;
    private final TrialRefundService trialRefundService;

    public SettlementPortImpl(EscrowService escrowService, TrialRefundService trialRefundService) {
        this.escrowService = escrowService;
        this.trialRefundService = trialRefundService;
    }

    @Override
    public long openEscrowAccount(String orderNo, long expectedTotalCents) {
        return escrowService.openEscrowAccount(orderNo, expectedTotalCents);
    }

    @Override
    public RefundTicket requestTrialRefund(String trialNo, long amountCents, String reasonCode) {
        TrialRefundService.RefundTicket ticket =
                trialRefundService.applyTrialRefund(trialNo, amountCents, reasonCode);
        return new RefundTicket(ticket.refundNo(), ticket.amount(), ticket.status());
    }
}
