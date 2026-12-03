package com.dianshi.reputation.domain;

import java.time.Instant;

/**
 * 评价（表 {@code review}，data-model §9，T068）。
 * <p>
 * 一单一评唯一约束 {@code uk_order_reviewer (lesson_no, reviewer_role, reviewer_account_id)}
 * 在仓储层落地；{@code teacherId} 冗余自所属课次，供按教师聚合评分（FR-024）。
 *
 * @param id                主键
 * @param reviewNo          评价业务编号
 * @param orderNo           所属订单
 * @param lessonNo          课次业务编号（必须为已消课课次）
 * @param teacherId         冗余教师 id（聚合维度）
 * @param reviewerRole      评价角色 GUARDIAN/STUDENT/TEACHER
 * @param reviewerAccountId 评价人账号 id
 * @param scores            四维评分 clarity/patience/effectiveness/punctuality（1–5）
 * @param content           评价正文（可空）
 * @param weightBps         防刷权重 0–10000 bps
 * @param weightReason      降权原因（RELATED_PARTY/SAME_DEVICE/NO_FULFILLMENT 等，可空）
 * @param proxyFlag         家长代评标记（学生 &lt;12 岁）
 * @param status            PUBLISHED/HIDDEN/BLOCKED
 * @param createdAt         创建时间（UTC）
 */
public record Review(
        Long id,
        String reviewNo,
        String orderNo,
        String lessonNo,
        long teacherId,
        ReviewerRole reviewerRole,
        long reviewerAccountId,
        ReviewScores scores,
        String content,
        int weightBps,
        String weightReason,
        boolean proxyFlag,
        ReviewStatus status,
        Instant createdAt) {

    /** 评价角色（data-model §9 reviewer_role）。 */
    public enum ReviewerRole {
        GUARDIAN, STUDENT, TEACHER
    }

    /** 评价可见状态（HIDDEN 不计入聚合与积分，T065 验收点）。 */
    public enum ReviewStatus {
        PUBLISHED, HIDDEN, BLOCKED
    }
}
