package com.dianshi.settlement.escrow;

import java.time.Instant;

/**
 * escrow_account 行（托管账户，订单维度）。
 */
public record EscrowAccount(
        long id,
        String orderNo,
        long expectedTotalCents,
        long totalIn,
        long totalSettled,
        long totalRefunded,
        long balance,
        String status) {

    public boolean active() {
        return "ACTIVE".equals(status);
    }
}
