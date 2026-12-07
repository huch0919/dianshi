package com.dianshi.safety.domain;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * 安全事件 JDBC 仓储（T076）：只插入/查询/清理坐标，不提供删除。
 */
@Repository
public class JdbcSafetyEventRepository implements SafetyEventRepository {

    private static final String INSERT_SQL = """
            INSERT INTO safety_event
                (sos_no, lesson_no, event_type, status, summary, latitude, longitude, triggered_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_COLUMNS = """
            SELECT id, sos_no, lesson_no, event_type, status, summary, latitude, longitude, triggered_at
            FROM safety_event
            """;
    private static final String SELECT_BY_SOS_SQL = SELECT_COLUMNS + " WHERE sos_no = ?";
    private static final String SELECT_LATEST_BY_LESSON_SQL = SELECT_COLUMNS
            + " WHERE lesson_no = ? AND event_type = ? ORDER BY triggered_at DESC, id DESC LIMIT 1";
    private static final String SELECT_ALL_SQL = SELECT_COLUMNS + " ORDER BY triggered_at, id";
    private static final String PURGE_COORDINATES_SQL = """
            UPDATE safety_event
            SET latitude = NULL, longitude = NULL
            WHERE triggered_at < ? AND (latitude IS NOT NULL OR longitude IS NOT NULL)
            """;

    private static final RowMapper<SafetyEvent> MAPPER = (rs, rowNum) -> {
        BigDecimal latitude = rs.getBigDecimal("latitude");
        BigDecimal longitude = rs.getBigDecimal("longitude");
        return new SafetyEvent(
                rs.getLong("id"),
                rs.getString("sos_no"),
                rs.getString("lesson_no"),
                SafetyEvent.EventType.valueOf(rs.getString("event_type")),
                SafetyEvent.Status.valueOf(rs.getString("status")),
                rs.getString("summary"),
                latitude == null ? null : latitude.doubleValue(),
                longitude == null ? null : longitude.doubleValue(),
                toInstant(rs.getTimestamp("triggered_at")));
    };

    private final JdbcTemplate jdbcTemplate;

    public JdbcSafetyEventRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public SafetyEvent save(SafetyEvent event) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, event.sosNo());
            ps.setString(2, event.lessonNo());
            ps.setString(3, event.eventType().name());
            ps.setString(4, event.status().name());
            ps.setString(5, event.summary());
            if (event.latitude() == null) {
                ps.setNull(6, java.sql.Types.DECIMAL);
            } else {
                ps.setBigDecimal(6, BigDecimal.valueOf(event.latitude()));
            }
            if (event.longitude() == null) {
                ps.setNull(7, java.sql.Types.DECIMAL);
            } else {
                ps.setBigDecimal(7, BigDecimal.valueOf(event.longitude()));
            }
            ps.setTimestamp(8, Timestamp.from(event.triggeredAt()));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return new SafetyEvent(key == null ? event.id() : key.longValue(), event.sosNo(), event.lessonNo(),
                event.eventType(), event.status(), event.summary(), event.latitude(), event.longitude(),
                event.triggeredAt());
    }

    @Override
    public Optional<SafetyEvent> findBySosNo(String sosNo) {
        return jdbcTemplate.query(SELECT_BY_SOS_SQL, MAPPER, sosNo).stream().findFirst();
    }

    @Override
    public Optional<SafetyEvent> findLatestByLesson(String lessonNo, SafetyEvent.EventType eventType) {
        return jdbcTemplate.query(SELECT_LATEST_BY_LESSON_SQL, MAPPER, lessonNo, eventType.name())
                .stream().findFirst();
    }

    @Override
    public List<SafetyEvent> findAll() {
        return jdbcTemplate.query(SELECT_ALL_SQL, MAPPER);
    }

    @Override
    public int purgeCoordinatesBefore(Instant cutoff) {
        return jdbcTemplate.update(PURGE_COORDINATES_SQL, Timestamp.from(cutoff));
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
