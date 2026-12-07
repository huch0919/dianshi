package com.dianshi.safety.sos;

import java.time.Instant;

/**
 * 一键求助响应（契约 SosRecord，T081）。
 *
 * @param sosNo           求助单号
 * @param triggeredAt     触发时间
 * @param notifiedGuardian 是否已通知家长
 * @param notifiedOps     是否已通知运营
 */
public record SosRecord(String sosNo, Instant triggeredAt, boolean notifiedGuardian, boolean notifiedOps) {
}
