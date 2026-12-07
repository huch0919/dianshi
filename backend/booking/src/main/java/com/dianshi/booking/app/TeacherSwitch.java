package com.dianshi.booking.app;

import java.time.Instant;

/**
 * 换师记录（表 {@code teacher_switch}，T094）。
 *
 * @param switchNo                换师单号
 * @param orderNo                 订单编号（同一课时包）
 * @param teacherId               被换下的教师 id
 * @param reasonCode              换师原因码
 * @param refundableAmount        未消课可退金额（分）
 * @param pendingArbitrationAmount 待仲裁金额（分）
 * @param createdAt               创建时间
 */
public record TeacherSwitch(
        String switchNo,
        String orderNo,
        long teacherId,
        String reasonCode,
        long refundableAmount,
        long pendingArbitrationAmount,
        Instant createdAt) {
}
