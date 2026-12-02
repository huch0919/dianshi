package com.dianshi.booking.app;

import java.time.Instant;

/**
 * 试课视图（契约 parent-api Trial + 实现超集）。
 * noShowParty/noShowAt/refundRatioBps 为 T109 爽约判定的验收可见性字段
 * （正常预约/未判爽约为 null；契约 Trial.status 七态）。
 */
public record TrialView(
        String trialNo,
        String status,
        long price,
        Instant startAt,
        Instant endAt,
        String noShowParty,
        Instant noShowAt,
        Integer refundRatioBps) {
}
