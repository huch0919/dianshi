package com.dianshi.bootstrap.adapters;

import java.util.Optional;

import com.dianshi.reputation.weight.ReviewRiskSignalProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 适配 reputation 防刷风险信号（T069）：履约状态、师生归属（监护账号）与设备指纹。
 */
@Component
public class ReviewRiskSignalAdapter implements ReviewRiskSignalProvider {

    private final JdbcTemplate jdbcTemplate;
    private final JdbcTemplate piiJdbcTemplate;

    public ReviewRiskSignalAdapter(JdbcTemplate jdbcTemplate,
                                   @Qualifier("piiJdbcTemplate") JdbcTemplate piiJdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.piiJdbcTemplate = piiJdbcTemplate;
    }

    @Override
    public boolean hasFulfilledLesson(String lessonNo) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM lesson
                WHERE lesson_no = ? AND status IN ('CONFIRMED', 'SETTLED')
                """, Long.class, lessonNo);
        return count != null && count > 0;
    }

    @Override
    public boolean isRelatedParty(long reviewerAccountId, long teacherId) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM `order`
                WHERE teacher_id = ? AND guardian_account_id = ?
                """, Long.class, teacherId, reviewerAccountId);
        return count != null && count > 0;
    }

    @Override
    public boolean sharesDevice(long reviewerAccountId, long teacherId) {
        Optional<Long> teacherAccountId = jdbcTemplate.query(
                        "SELECT account_id FROM teacher WHERE id = ?",
                        (rs, rowNum) -> rs.getLong("account_id"), teacherId)
                .stream().findFirst();
        if (teacherAccountId.isEmpty()) {
            return false;
        }
        Long count = piiJdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM pii_device_fingerprint a
                JOIN pii_device_fingerprint b ON a.fingerprint_hash = b.fingerprint_hash
                WHERE a.account_id = ? AND b.account_id = ?
                """, Long.class, reviewerAccountId, teacherAccountId.get());
        return count != null && count > 0;
    }
}
