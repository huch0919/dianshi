package com.dianshi.settlement.port;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.dianshi.settlement.audit.SettlementAuditListener;
import com.dianshi.settlement.escrow.EscrowService;
import com.dianshi.settlement.ledger.LedgerEntry;
import com.dianshi.settlement.ledger.LedgerRepository;
import com.dianshi.settlement.refund.PartialRefundService;
import com.dianshi.settlement.refund.TrialRefundService;

/**
 * SettlementPort 实现：booking 经此端口与资金上下文交互（plan：booking ──► settlement(port)）。
 * 幂等承诺由 {@link EscrowService#openEscrowAccount}、{@link TrialRefundService#applyTrialRefund}
 * 与 {@link PartialRefundService#applyPartialRefund} 保证。
 */
@Component
public class SettlementPortImpl implements SettlementPort {

    private final EscrowService escrowService;
    private final TrialRefundService trialRefundService;
    private final PartialRefundService partialRefundService;
    private final LedgerRepository ledgerRepository;
    private final SettlementAuditListener auditListener;

    public SettlementPortImpl(EscrowService escrowService,
                              TrialRefundService trialRefundService,
                              PartialRefundService partialRefundService,
                              LedgerRepository ledgerRepository,
                              SettlementAuditListener auditListener) {
        this.escrowService = escrowService;
        this.trialRefundService = trialRefundService;
        this.partialRefundService = partialRefundService;
        this.ledgerRepository = ledgerRepository;
        this.auditListener = auditListener;
    }

    @Override
    public long openEscrowAccount(String orderNo, long expectedTotalCents) {
        return escrowService.openEscrowAccount(orderNo, expectedTotalCents);
    }

    @Override
    public RefundTicket requestTrialRefund(String trialNo, long amountCents, String reasonCode) {
        TrialRefundService.RefundTicket ticket =
                trialRefundService.applyTrialRefund(trialNo, amountCents, reasonCode);
        auditListener.refundAccepted(ticket.refundNo(), trialNo, ticket.amount(), ticket.status());
        return new RefundTicket(ticket.refundNo(), ticket.amount(), ticket.status());
    }

    @Override
    public RefundTicket requestPartialRefund(String orderNo, long amountCents, String reasonCode) {
        TrialRefundService.RefundTicket ticket =
                partialRefundService.applyPartialRefund(orderNo, amountCents, reasonCode);
        auditListener.refundAccepted(ticket.refundNo(), orderNo, ticket.amount(), ticket.status());
        return new RefundTicket(ticket.refundNo(), ticket.amount(), ticket.status());
    }

    /**
     * 收入明细：取 LESSON_SETTLE（教师到手）与 PLATFORM_FEE（服务费）两类课次级流水，
     * 按 lesson_no 汇总为一行——gross = 到手 + 服务费，settledAt 取该课次流水最新发生时间。
     */
    @Override
    public List<EarningLine> listEarnings(Collection<String> orderNos) {
        if (orderNos == null || orderNos.isEmpty()) {
            return List.of();
        }
        Map<String, List<LedgerEntry>> byLesson = new LinkedHashMap<>();
        for (LedgerEntry row : ledgerRepository.listEarningRows(orderNos)) {
            if (row.lessonNo() == null) {
                continue;
            }
            byLesson.computeIfAbsent(row.lessonNo(), key -> new ArrayList<>()).add(row);
        }
        List<EarningLine> lines = new ArrayList<>(byLesson.size());
        byLesson.forEach((lessonNo, rows) -> {
            long net = rows.stream()
                    .filter(row -> "LESSON_SETTLE".equals(row.entryType()))
                    .mapToLong(LedgerEntry::amount).sum();
            long fee = rows.stream()
                    .filter(row -> "PLATFORM_FEE".equals(row.entryType()))
                    .mapToLong(LedgerEntry::amount).sum();
            Instant settledAt = rows.stream().map(LedgerEntry::occurredAt)
                    .filter(Objects::nonNull).max(Instant::compareTo).orElse(null);
            lines.add(new EarningLine(rows.get(0).ledgerNo(), rows.get(0).orderNo(), lessonNo,
                    net + fee, fee, net, settledAt));
        });
        lines.sort(Comparator.comparing(EarningLine::settledAt,
                Comparator.nullsFirst(Comparator.naturalOrder())));
        return lines;
    }
}
