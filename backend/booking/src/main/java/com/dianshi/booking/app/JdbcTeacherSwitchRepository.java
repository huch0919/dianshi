package com.dianshi.booking.app;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * 换师记录 JDBC 仓储（T094）。
 */
@Repository
public class JdbcTeacherSwitchRepository implements TeacherSwitchRepository {

    private static final String INSERT_SQL = """
            INSERT INTO teacher_switch (switch_no, order_no, teacher_id, reason_code,
                                        refundable_amount, pending_arbitration_amount, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_SQL = """
            SELECT switch_no, order_no, teacher_id, reason_code, refundable_amount,
                   pending_arbitration_amount, created_at
            FROM teacher_switch
            """;

    private static final RowMapper<TeacherSwitch> MAPPER = (rs, rowNum) -> new TeacherSwitch(
            rs.getString("switch_no"),
            rs.getString("order_no"),
            rs.getLong("teacher_id"),
            rs.getString("reason_code"),
            rs.getLong("refundable_amount"),
            rs.getLong("pending_arbitration_amount"),
            toInstant(rs.getTimestamp("created_at")));

    private final JdbcTemplate jdbcTemplate;

    public JdbcTeacherSwitchRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public TeacherSwitch save(TeacherSwitch record) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, record.switchNo());
            ps.setString(2, record.orderNo());
            ps.setLong(3, record.teacherId());
            ps.setString(4, record.reasonCode());
            ps.setLong(5, record.refundableAmount());
            ps.setLong(6, record.pendingArbitrationAmount());
            ps.setTimestamp(7, Timestamp.from(record.createdAt()));
            return ps;
        }, keyHolder);
        return record;
    }

    @Override
    public long countByOrderNo(String orderNo) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM teacher_switch WHERE order_no = ?", Long.class, orderNo);
        return count == null ? 0 : count;
    }

    @Override
    public List<TeacherSwitch> listByTeacherId(long teacherId) {
        return jdbcTemplate.query(SELECT_SQL + " WHERE teacher_id = ? ORDER BY created_at DESC",
                MAPPER, teacherId);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
