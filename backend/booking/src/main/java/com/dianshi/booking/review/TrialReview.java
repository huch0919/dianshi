package com.dianshi.booking.review;

import java.time.Instant;
import java.util.Map;

/**
 * 试课三方评价（表 trial_review，data-model 未定义、属 M3 补充）。
 * uk_trial_reviewer (trial_no, reviewer_role) 保证家长/学生/教师各一条。
 */
public record TrialReview(
        Long id,
        String reviewNo,
        String trialNo,
        String reviewerRole,
        long reviewerAccountId,
        Map<String, Integer> scores,
        String content,
        boolean proxyFlag,
        Instant createdAt) {
}
