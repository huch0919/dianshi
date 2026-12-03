package com.dianshi.booking.app;

import java.time.Instant;
import java.util.List;

/**
 * 教师收入页（契约 teacher-api EarningsPage）：按课次的收入行与期内到手合计。
 * 资金行经 settlement 端口取得（settlement 不读业务库），booking 仅按 settledAt 过滤期内数据。
 */
public record EarningsPage(List<EarningsItem> items, long periodNetTotal) {

    /** 收入行：gross = 课时金额，platformFee = 服务费，net = 教师到手（均为分）。 */
    public record EarningsItem(
            String ledgerNo,
            String lessonNo,
            long grossAmount,
            long platformFee,
            long netAmount,
            Instant settledAt) {
    }
}
