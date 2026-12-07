package com.dianshi.safety.trip;

import java.time.Instant;

/**
 * 到课打卡结果（契约 CheckinResult，T080）。
 *
 * @param checkinAt      打卡时间
 * @param distanceMeters 与教师授课基准点的距离（米）
 * @param withinRadius   是否在授课半径内
 */
public record CheckinResult(Instant checkinAt, int distanceMeters, boolean withinRadius) {
}
