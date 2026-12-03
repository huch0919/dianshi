package com.dianshi.reputation.credit;

import java.time.Instant;

/**
 * 积分事件（表 {@code credit_event}，data-model §10，append-only）。
 * <p>
 * {@code uk_source_type (source_no, event_type)} 保证同一事实不重复计分；
 * {@code idx_teacher_time (teacher_id, occurred_at)} 支持按时间点回放。
 * <b>本记录只追加不可更新/删除</b>（宪法 VI 积分不可变现 + FR-026）。
 *
 * @param id        主键
 * @param eventNo   事件业务编号（唯一）
 * @param teacherId 教师 id
 * @param eventType 事件类型 LESSON_DONE/RENEWAL/REVIEW_GOOD/REVIEW_BAD/NO_SHOW/COMPLAINT/ADJUST
 * @param sourceNo  来源单据号（课次/订单/评价/仲裁）
 * @param delta     分值变化（可负）
 * @param occurredAt 事实发生时间（回放基准）
 */
public record CreditEvent(
        Long id,
        String eventNo,
        long teacherId,
        CreditEventType eventType,
        String sourceNo,
        int delta,
        Instant occurredAt) {

    /** 积分事件类型白名单（data-model §10，两表均无金额字段——积分不可变现）。 */
    public enum CreditEventType {
        LESSON_DONE, RENEWAL, REVIEW_GOOD, REVIEW_BAD, NO_SHOW, COMPLAINT, ADJUST
    }
}
