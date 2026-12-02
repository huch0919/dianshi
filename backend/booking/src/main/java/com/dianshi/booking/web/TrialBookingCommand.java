package com.dianshi.booking.web;

import java.time.Instant;

/**
 * 试课预约请求体（契约 POST /v1/trials：demandNo/teacherNo/startAt/endAt/mode 必填，
 * matchNo 可选）。
 */
public record TrialBookingCommand(
        String demandNo,
        String teacherNo,
        String matchNo,
        Instant startAt,
        Instant endAt,
        String mode) {
}
