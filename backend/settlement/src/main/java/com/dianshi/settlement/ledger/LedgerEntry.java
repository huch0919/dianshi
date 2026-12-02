package com.dianshi.settlement.ledger;

import java.time.Instant;

/**
 * settlement_ledger 行（资金台账，data-model §8）。
 * amount 恒正，入账 direction=1、出账 direction=-1。
 */
public record LedgerEntry(
        String ledgerNo,
        String orderNo,
        String lessonNo,
        String entryType,
        int direction,
        long amount,
        Integer feeBps,
        String party,
        String externalTxnNo,
        String idemKey,
        Instant occurredAt) {
}
