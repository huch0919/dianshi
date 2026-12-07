package com.dianshi.ops.action;

import java.time.Instant;

/**
 * 运营处置动作（表 {@code account_action}，T087）。
 *
 * @param id          主键
 * @param actionNo    处置单号
 * @param targetNo    目标业务编号
 * @param actionType  动作类型
 * @param status      状态
 * @param reason      处置理由
 * @param requesterId 提交人账号
 * @param reviewerId  复核人账号
 * @param createdAt   提交时间
 * @param reviewedAt  复核时间
 */
public record AccountAction(
        Long id,
        String actionNo,
        String targetNo,
        ActionType actionType,
        Status status,
        String reason,
        long requesterId,
        Long reviewerId,
        Instant createdAt,
        Instant reviewedAt) {

    /** 处置动作类型；FREEZE/REMOVE 必须双人复核。 */
    public enum ActionType {
        DOWNWEIGHT, FREEZE, REMOVE;

        public boolean requiresDualReview() {
            return this == FREEZE || this == REMOVE;
        }
    }

    /** 处置状态。 */
    public enum Status {
        PENDING_REVIEW, APPROVED, REJECTED
    }
}
