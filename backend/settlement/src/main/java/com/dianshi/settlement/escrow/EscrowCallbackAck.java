package com.dianshi.settlement.escrow;

/**
 * 回调受理回执（契约 EscrowCallbackAck）。
 * received 恒 true；duplicate=true 表示该 escrowTxnNo 已处理过、本次未记账。
 */
public record EscrowCallbackAck(boolean received, boolean duplicate, String escrowTxnNo) {

    public static EscrowCallbackAck of(String escrowTxnNo, boolean duplicate) {
        return new EscrowCallbackAck(true, duplicate, escrowTxnNo);
    }
}
