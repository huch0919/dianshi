package com.dianshi.bootstrap.adapters;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.ops.risk.ReviewSignalPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 适配 ops 评价风控信号端口（T088）：
 * 评价 → 教师编号、设备指纹（pii_device_fingerprint）、履约状态（lesson.status）。
 * 关系链互评需外部关系图谱，当前无该数据源时返回 false（不误报）。
 */
@Component
public class ReviewSignalAdapter implements ReviewSignalPort {

    private final JdbcTemplate jdbcTemplate;
    private final JdbcTemplate piiJdbcTemplate;

    public ReviewSignalAdapter(JdbcTemplate jdbcTemplate,
                               @Qualifier("piiJdbcTemplate") JdbcTemplate piiJdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.piiJdbcTemplate = piiJdbcTemplate;
    }

    @Override
    public List<ReviewSignal> recentReviews(Instant since) {
        Map<Long, String> devices = deviceFingerprints();
        return jdbcTemplate.query("""
                SELECT r.review_no, r.reviewer_account_id, r.created_at, t.teacher_no, l.status AS lesson_status
                FROM review r
                LEFT JOIN teacher t ON t.id = r.teacher_id
                LEFT JOIN lesson l ON l.lesson_no = r.lesson_no
                WHERE r.created_at >= ?
                ORDER BY r.created_at
                """, (rs, rowNum) -> {
            String lessonStatus = rs.getString("lesson_status");
            boolean fulfilled = "CONFIRMED".equals(lessonStatus) || "SETTLED".equals(lessonStatus);
            long accountId = rs.getLong("reviewer_account_id");
            return new ReviewSignal(
                    rs.getString("review_no"),
                    rs.getString("teacher_no"),
                    accountId,
                    devices.get(accountId),
                    false,
                    fulfilled,
                    toInstant(rs.getTimestamp("created_at")));
        }, Timestamp.from(since));
    }

    private Map<Long, String> deviceFingerprints() {
        Map<Long, String> devices = new HashMap<>();
        piiJdbcTemplate.query("SELECT account_id, fingerprint_hash FROM pii_device_fingerprint",
                rs -> {
                    devices.put(rs.getLong("account_id"), rs.getString("fingerprint_hash"));
                });
        return devices;
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
