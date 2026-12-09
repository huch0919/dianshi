package com.dianshi.bootstrap.adapters;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

import com.dianshi.safety.trip.LessonAccessPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 课次归属适配（002 移动端 T062/T064）：课次教师账号、监护人账号与预约时段。
 *
 * <p>safety 模块不直连 booking/catalog 表，由 bootstrap 适配（与 {@link TripSafetyAdapter} 同风格）。</p>
 */
@Component
public class LessonAccessAdapter implements LessonAccessPort {

    private static final String SQL = """
            SELECT t.account_id          AS teacher_account_id,
                   o.guardian_account_id AS guardian_account_id,
                   l.scheduled_start,
                   l.scheduled_end
            FROM lesson l
            JOIN teacher t ON t.id = l.teacher_id
            JOIN `order` o ON o.order_no = l.order_no
            WHERE l.lesson_no = ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public LessonAccessAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<LessonAccess> findByLessonNo(String lessonNo) {
        return jdbcTemplate.query(SQL, (rs, rowNum) -> new LessonAccess(
                        rs.getLong("teacher_account_id"),
                        rs.getLong("guardian_account_id"),
                        toInstant(rs.getTimestamp("scheduled_start")),
                        toInstant(rs.getTimestamp("scheduled_end"))),
                lessonNo).stream().findFirst();
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
