package com.dianshi.booking.review;

import java.time.Instant;
import java.util.Map;

/**
 * 试课评价视图（契约 parent-api Review + 实现超集）。
 */
public record TrialReviewView(
        String reviewNo,
        String trialNo,
        String reviewerRole,
        Map<String, Integer> scores,
        String content,
        boolean proxyFlag,
        Instant createdAt) {
}
