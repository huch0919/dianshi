package com.dianshi.booking.web;

import java.util.Map;

/**
 * 试课评价请求体（契约 POST /v1/trials/{trialNo}/reviews：reviewerRole/scores 必填，
 * scores 四维 clarity/patience/effectiveness/punctuality 各 1..5；
 * 学生 <12 岁由家长代评需置 proxyByGuardian=true）。
 */
public record ReviewCommand(
        String reviewerRole,
        Map<String, Integer> scores,
        String content,
        Boolean proxyByGuardian) {
}
