package com.dianshi.ops.dispute;

import java.time.Instant;

/**
 * 争议记录（表 {@code dispute}，data-model §11）。
 *
 * @param id            主键
 * @param disputeNo     争议业务编号
 * @param orderNo       订单业务编号
 * @param status        状态
 * @param decideDeadline 裁决截止时间
 * @param decisionCode  裁决结果码（超时为 TIMEOUT_REFUND_GUARDIAN）
 */
public record Dispute(
        Long id,
        String disputeNo,
        String orderNo,
        DisputeStateMachine status,
        Instant decideDeadline,
        String decisionCode) {
}
