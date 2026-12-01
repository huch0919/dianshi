package com.dianshi.catalog.verify;

import java.time.Instant;
import java.util.List;

import com.dianshi.catalog.domain.ApplicationRecord;

/**
 * 入驻申请视图：教师端查询需能看到驳回原因（驳回后非空）；
 * 运营待审清单需含 education/teachYears。
 */
public record ApplicationView(
        String applicationNo,
        String status,
        List<String> rejectReasons,
        Instant submittedAt,
        String education,
        Integer teachYears) {

    public static ApplicationView from(ApplicationRecord record) {
        return new ApplicationView(record.applicationNo(), record.status(), record.rejectReasons(),
                record.submittedAt(), record.education(), record.teachYears());
    }
}
