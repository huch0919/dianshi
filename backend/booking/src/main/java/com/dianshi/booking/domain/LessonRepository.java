package com.dianshi.booking.domain;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.common.error.IllegalStateTransitionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * {@code lesson} 表 JDBC 仓储（record + JdbcTemplate，风格照 OrderRepository）。
 * <ul>
 *   <li>uk_lesson_no 冲突抛 DuplicateKeyException（同 order 重复建课由应用层先查再插保证幂等）；</li>
 *   <li>状态推进一律带 from 条件乐观推进（WHERE status = ?），0 行即并发冲突/已推进；</li>
 *   <li>markFinished/markConfirmed 内含 {@link LessonStates} 迁移守卫（白名单外抛
 *       {@link IllegalStateTransitionException}，40904）；</li>
 *   <li>超时扫描走 idx_status_deadline（status, confirm_deadline），教师排期走 idx_teacher_time。</li>
 * </ul>
 */
@Repository
public class LessonRepository {

    private static final String INSERT_SQL = """
            INSERT INTO lesson (lesson_no, order_no, seq_no, teacher_id, student_id, room_id,
                                scheduled_start, scheduled_end, mode, confirm_deadline, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_SQL = """
            SELECT id, lesson_no, order_no, seq_no, teacher_id, student_id, room_id, scheduled_start,
                   scheduled_end, mode, teacher_checkin_at, confirm_deadline, confirmed_at, status,
                   no_show_party, no_show_at, refund_ratio_bps, created_at
            FROM lesson
            """;

    private static final RowMapper<Lesson> ROW_MAPPER = (rs, rowNum) -> new Lesson(
            rs.getLong("id"),
            rs.getString("lesson_no"),
            rs.getString("order_no"),
            rs.getInt("seq_no"),
            rs.getLong("teacher_id"),
            rs.getLong("student_id"),
            readNullableLong(rs, "room_id"),
            toInstant(rs.getTimestamp("scheduled_start")),
            toInstant(rs.getTimestamp("scheduled_end")),
            rs.getString("mode"),
            toInstant(rs.getTimestamp("teacher_checkin_at")),
            toInstant(rs.getTimestamp("confirm_deadline")),
            toInstant(rs.getTimestamp("confirmed_at")),
            LessonStates.valueOf(rs.getString("status")),
            rs.getString("no_show_party"),
            toInstant(rs.getTimestamp("no_show_at")),
            readNullableInt(rs, "refund_ratio_bps"),
            toInstant(rs.getTimestamp("created_at")));

    private final JdbcTemplate jdbcTemplate;

    public LessonRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * 插入课次（status 由调用方给定，自动排课恒为 SCHEDULED）；teacher_checkin_at/confirmed_at/
     * no_show 三列创建时恒为空（由后续履约动作写入）。uk_lesson_no 冲突抛 DuplicateKeyException。
     */
    public void insert(Lesson lesson) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, lesson.lessonNo());
            ps.setString(2, lesson.orderNo());
            ps.setInt(3, lesson.seqNo());
            ps.setLong(4, lesson.teacherId());
            ps.setLong(5, lesson.studentId());
            if (lesson.roomId() == null) {
                ps.setNull(6, Types.BIGINT);
            } else {
                ps.setLong(6, lesson.roomId());
            }
            ps.setTimestamp(7, Timestamp.from(lesson.scheduledStart()));
            ps.setTimestamp(8, Timestamp.from(lesson.scheduledEnd()));
            ps.setString(9, lesson.mode());
            ps.setTimestamp(10, Timestamp.from(lesson.confirmDeadline()));
            ps.setString(11, lesson.status().name());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("lesson 插入未返回自增主键");
        }
    }

    public Optional<Lesson> findByLessonNo(String lessonNo) {
        List<Lesson> rows = jdbcTemplate.query(SELECT_SQL + " WHERE lesson_no = ?", ROW_MAPPER, lessonNo);
        return rows.stream().findFirst();
    }

    /** 同订单全部课次（idx_order），按 seq_no 升序。 */
    public List<Lesson> listByOrderNo(String orderNo) {
        return jdbcTemplate.query(
                SELECT_SQL + " WHERE order_no = ? ORDER BY seq_no", ROW_MAPPER, orderNo);
    }

    /**
     * 教师课次列表（idx_teacher_time；from/to 可空——契约 GET /v1/teacher/lessons 的查询窗可选），
     * 按上课时间升序。
     */
    public List<Lesson> listByTeacher(long teacherId, Instant from, Instant to) {
        StringBuilder where = new StringBuilder(" WHERE teacher_id = ?");
        List<Object> args = new ArrayList<>();
        args.add(teacherId);
        if (from != null) {
            where.append(" AND scheduled_start >= ?");
            args.add(Timestamp.from(from));
        }
        if (to != null) {
            where.append(" AND scheduled_start < ?");
            args.add(Timestamp.from(to));
        }
        where.append(" ORDER BY scheduled_start, seq_no LIMIT 500");
        return jdbcTemplate.query(SELECT_SQL + where, ROW_MAPPER, args.toArray());
    }

    /** 按 from 条件乐观推进状态（并发已推进/非法边由守卫拒绝），返回受影响行数。 */
    public int updateStatus(String lessonNo, LessonStates from, LessonStates to) {
        return jdbcTemplate.update(
                "UPDATE lesson SET status = ?, version = version + 1 WHERE lesson_no = ? AND status = ?",
                to.name(), lessonNo, from.name());
    }

    /**
     * 完课落库（T056）：一条 SQL 完成 FINISHED→PENDING_CONFIRM 并写入确认截止时间。
     * finishedAt 为完课事实时间，confirmDeadline 由服务层按 finished_at + 48h 推导后传入
     * （lesson 表无 finished_at 列，confirm_deadline 即其投影）。先做白名单守卫，再条件推进。
     */
    public int markFinished(String lessonNo, Instant finishedAt, Instant confirmDeadline) {
        LessonStates.assertTransition(LessonStates.FINISHED, LessonStates.PENDING_CONFIRM);
        return jdbcTemplate.update("""
                UPDATE lesson
                SET status = ?, confirm_deadline = ?, version = version + 1
                WHERE lesson_no = ? AND status = ?
                """, LessonStates.PENDING_CONFIRM.name(), Timestamp.from(confirmDeadline),
                lessonNo, LessonStates.FINISHED.name());
    }

    /**
     * 家长确认消课（T057）：守卫 PENDING_CONFIRM→CONFIRMED 后条件推进并写 confirmed_at；
     * 返回受影响行数（0 = 状态已被并发推进/已仲裁）。
     */
    public int markConfirmed(String lessonNo, Instant confirmedAt) {
        LessonStates.assertTransition(LessonStates.PENDING_CONFIRM, LessonStates.CONFIRMED);
        return jdbcTemplate.update("""
                UPDATE lesson
                SET status = ?, confirmed_at = ?, version = version + 1
                WHERE lesson_no = ? AND status = ?
                """, LessonStates.CONFIRMED.name(), Timestamp.from(confirmedAt),
                lessonNo, LessonStates.PENDING_CONFIRM.name());
    }

    /**
     * 结算回写条件推进（T097）：仅 CONFIRMED→SETTLED 命中才更新，返回受影响行数；
     * 非 CONFIRMED（乱序/重复/已仲裁）返回 0 行由监听器记日志跳过。
     */
    public int markSettledTry(String lessonNo) {
        return jdbcTemplate.update("""
                UPDATE lesson SET status = ?, version = version + 1
                WHERE lesson_no = ? AND status = ?
                """, LessonStates.SETTLED.name(), lessonNo, LessonStates.CONFIRMED.name());
    }

    /** 超时扫描（T059，idx_status_deadline）：指定状态且 confirm_deadline 早于给定时刻的课次。 */
    public List<Lesson> listByStatusDeadlineBefore(LessonStates status, Instant before) {
        return jdbcTemplate.query(SELECT_SQL + """
                WHERE status = ? AND confirm_deadline < ?
                ORDER BY confirm_deadline
                LIMIT 200
                """, ROW_MAPPER, status.name(), Timestamp.from(before));
    }

    /**
     * 开课提醒扫描（T058）：指定状态且 scheduled_start 落在 [from, to) 的课次，按开始时间升序。
     * 无 (status, scheduled_start) 联合索引，单次扫描上限 200 条（提醒窗口仅 1 小时，量级可控）。
     */
    public List<Lesson> listByStatusStartBetween(LessonStates status, Instant from, Instant to) {
        return jdbcTemplate.query(SELECT_SQL + """
                WHERE status = ? AND scheduled_start >= ? AND scheduled_start < ?
                ORDER BY scheduled_start
                LIMIT 200
                """, ROW_MAPPER, status.name(), Timestamp.from(from), Timestamp.from(to));
    }

    /** 确认消课催办扫描（T058）：指定状态且 confirm_deadline 落在 [from, to) 的课次（走 idx_status_deadline）。 */
    public List<Lesson> listByStatusDeadlineBetween(LessonStates status, Instant from, Instant to) {
        return jdbcTemplate.query(SELECT_SQL + """
                WHERE status = ? AND confirm_deadline >= ? AND confirm_deadline < ?
                ORDER BY confirm_deadline
                LIMIT 200
                """, ROW_MAPPER, status.name(), Timestamp.from(from), Timestamp.from(to));
    }

    /** 订单内指定状态集合的课次数（消课统计：CONFIRMED/SETTLED 计已消，PENDING_ARBITRATION 计待仲裁）。 */
    public long countByOrderStatus(String orderNo, Collection<LessonStates> statuses) {
        if (statuses.isEmpty()) {
            return 0;
        }
        String placeholders = statuses.stream().map(status -> "?").collect(Collectors.joining(", "));
        List<Object> args = new ArrayList<>();
        args.add(orderNo);
        statuses.forEach(status -> args.add(status.name()));
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM lesson WHERE order_no = ? AND status IN (" + placeholders + ")",
                Long.class, args.toArray());
        return count == null ? 0 : count;
    }

    // ---------------------------------------------------------------- helpers

    private static Long readNullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Integer readNullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
