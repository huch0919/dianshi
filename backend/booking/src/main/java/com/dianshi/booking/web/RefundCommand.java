package com.dianshi.booking.web;

/**
 * 订单退费申请（契约 POST /v1/orders/{orderNo}/refunds）：reasonCode 必填
 * （SWITCH_TEACHER/SCHEDULE_CONFLICT/EFFECT/OTHER），note 可选备注（不落库）。
 */
public record RefundCommand(String reasonCode, String note) {
}
