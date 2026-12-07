package com.dianshi.bootstrap.adapters;

import java.util.Optional;

import com.dianshi.safety.trip.TeacherLocationPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 适配 safety 的教师授课基准点（T080）：坐标取自 teacher.base_location。
 */
@Component
public class TripSafetyAdapter implements TeacherLocationPort {

    private final JdbcTemplate jdbcTemplate;

    public TripSafetyAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<TeacherLocation> findByLessonNo(String lessonNo) {
        return jdbcTemplate.query("""
                SELECT ST_Y(t.base_location) AS lat, ST_X(t.base_location) AS lon, t.radius_m
                FROM lesson l JOIN teacher t ON t.id = l.teacher_id
                WHERE l.lesson_no = ? AND t.base_location IS NOT NULL AND t.radius_m IS NOT NULL
                """, (rs, rowNum) -> new TeacherLocation(
                        rs.getDouble("lat"), rs.getDouble("lon"), rs.getInt("radius_m")),
                lessonNo).stream().findFirst();
    }
}
