package com.dianshi.booking.web;

/**
 * 换师请求体（契约 POST /v1/orders/{orderNo}/switch-teacher）。
 */
public record SwitchTeacherCommand(String reasonCode, String note, String targetTeacherNo) {
}
