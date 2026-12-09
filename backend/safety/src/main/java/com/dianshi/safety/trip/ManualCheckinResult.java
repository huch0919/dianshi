package com.dianshi.safety.trip;

import java.time.Instant;

/**
 * 手动确认到课结果（002 移动端 T063，契约 ManualCheckinResult）。
 *
 * @param checkinNo   打卡记录编号（写 {@code safety_event.sos_no}，CK 前缀）
 * @param checkedInAt 确认时间（UTC）
 * @param source      固定 MANUAL_CONFIRM，显式标记无定位来源
 * @param located     固定 false（不伪装为有定位打卡）
 */
public record ManualCheckinResult(String checkinNo, Instant checkedInAt, String source, boolean located) {
}
