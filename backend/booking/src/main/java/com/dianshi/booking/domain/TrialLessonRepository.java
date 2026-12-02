package com.dianshi.booking.domain;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.dianshi.booking.statemachine.TrialStates;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * trial_lesson 表 JDBC 仓储（record + JdbcTemplate，风格照 catalog/demand）。
 * <ul>
 *   <li>uk_trial_no / uk_student_teacher_discount 冲突抛 {@link DuplicateKeyException}，
 *       由应用层翻译为 409「同一师生仅享一次试课优惠」；</li>
 *   <li>状态推进一律带 from 条件乐观推进（WHERE status = ?），0 行即并发冲突；</li>
 *   <li>markNoShow/markCanceled 内含状态迁移守卫（{@link TrialStates} 白名单）。</li>
 * </ul>
 */
@Repository
public class TrialLessonRepository {

    private static final String INSERT_SQL = """
            INSERT INTO trial_lesson (trial_no, student_id, teacher_id, match_no, scheduled_start,
                                      scheduled_end, mode, price, status, discount_used)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_SQL = """
            SELECT id, trial_no, student_id, teacher_id, match_no, scheduled_start, scheduled_end,
                   mode, price, status, discount_used, no_show_party, no_show_at, refund_ratio_bps, created_at
            FROM trial_lesson
            """;

    private static final RowMapper<TrialLesson> ROW_MAPPER = (rs, rowNum) -> new TrialLesson(
            rs.getLong("id"),
            rs.getString("trial_no"),
            rs.getLong("student_id"),
            rs.getLong("teacher_id"),
            rs.getString("match_no"),
            toInstant(rs.getTimestamp("scheduled_start")),
            toInstant(rs.getTimestamp("scheduled_end")),
            rs.getString("mode"),
            rs.getLong("price"),
            TrialStates.valueOf(rs.getString("status")),
            rs.getBoolean("discount_used"),
            rs.getString("no_show_party"),
            toInstant(rs.getTimestamp("no_show_at")),
            readNullableInt(rs, "refund_ratio_bps"),
            toInstant(rs.getTimestamp("created_at")));

    private final JdbcTemplate jdbcTemplate;

    public TrialLessonRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 插入试课；uk_trial_no / uk_student_teacher_discount 冲突抛 {@link DuplicateKeyException}。 */
    public void insert(TrialLesson trial) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, trial.trialNo());
            ps.setLong(2, trial.studentId());
            ps.setLong(3, trial.teacherId());
            if (trial.matchNo() == null) {
                ps.setNull(4, java.sql.Types.VARCHAR);
            } else {
                ps.setString(4, trial.matchNo());
            }
            ps.setTimestamp(5, Timestamp.from(trial.scheduledStart()));
            ps.setTimestamp(6, Timestamp.from(trial.scheduledEnd()));
            ps.setString(7, trial.mode());
            ps.setLong(8, trial.price());
            ps.setString(9, trial.status().name());
            ps.setBoolean(10, trial.discountUsed());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("trial_lesson 插入未返回自增主键");
        }
    }

    public Optional<TrialLesson> findByTrialNo(String trialNo) {
        return first(jdbcTemplate.query(SELECT_SQL + " WHERE trial_no = ?", ROW_MAPPER, trialNo));
    }

    /** 同一师生最新一条试课记录（含历史优惠消耗痕迹）。 */
    public Optional<TrialLesson> findByStudentIdAndTeacherIdLatest(long studentId, long teacherId) {
        return first(jdbcTemplate.query(
                SELECT_SQL + " WHERE student_id = ? AND teacher_id = ? ORDER BY id DESC LIMIT 1",
                ROW_MAPPER, studentId, teacherId));
    }

    /**
     * 教师在给定时间窗内仍在占用（BOOKED/STARTED）的试课，供档期冲突检查
     * （idx_teacher_time + 重叠条件 scheduled_start &lt; end AND scheduled_end &gt; start）。
     */
    public List<TrialLesson> listByTeacherAndTimeRange(long teacherId, Instant start, Instant end) {
        return jdbcTemplate.query(SELECT_SQL + """
                WHERE teacher_id = ? AND status IN ('BOOKED', 'STARTED')
                  AND scheduled_start < ? AND scheduled_end > ?
                ORDER BY scheduled_start
                """, ROW_MAPPER, teacherId, Timestamp.from(end), Timestamp.from(start));
    }

    /** 学生自身其他仍在占用（BOOKED/STARTED）且与时间窗重叠的试课（双向冲突校验的另一侧）。 */
    public List<TrialLesson> listByStudentAndTimeRange(long studentId, Instant start, Instant end) {
        return jdbcTemplate.query(SELECT_SQL + """
                WHERE student_id = ? AND status IN ('BOOKED', 'STARTED')
                  AND scheduled_start < ? AND scheduled_end > ?
                ORDER BY scheduled_start
                """, ROW_MAPPER, studentId, Timestamp.from(end), Timestamp.from(start));
    }

    /** 按白名单 from 条件乐观推进状态（并发已推进返回 0），返回受影响行数。 */
    public int updateStatus(String trialNo, TrialStates from, TrialStates to) {
        return jdbcTemplate.update(
                "UPDATE trial_lesson SET status = ?, version = version + 1 WHERE trial_no = ? AND status = ?",
                to.name(), trialNo, from.name());
    }

    /**
     * 爽约判定落库（T109）：内部读当前状态做 {@link TrialStates} 迁移守卫
     * （仅 BOOKED/STARTED 可判爽约），再以 from 条件乐观写入 no_show 三列并推进状态。
     */
    public void markNoShow(String trialNo, NoShowParty party, Instant occurredAt, int refundRatioBps) {
        TrialLesson trial = findByTrialNo(trialNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "试课不存在：" + trialNo));
        TrialStates target = switch (party) {
            case TEACHER -> TrialStates.NO_SHOW_TEACHER;
            case GUARDIAN -> TrialStates.NO_SHOW_GUARDIAN;
            default -> throw new IllegalArgumentException("试课爽约判定仅支持 TEACHER/GUARDIAN：" + party);
        };
        TrialStates.assertTransition(trial.status(), target);
        int rows = jdbcTemplate.update("""
                UPDATE trial_lesson
                SET status = ?, no_show_party = ?, no_show_at = ?, refund_ratio_bps = ?, version = version + 1
                WHERE trial_no = ? AND status = ?
                """, target.name(), party.name(), Timestamp.from(occurredAt), refundRatioBps,
                trialNo, trial.status().name());
        if (rows == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "试课状态已被并发处理：" + trialNo);
        }
    }

    /**
     * 家长提前 ≥2h 正常取消：守卫 BOOKED → CANCELED 后乐观写入退款比例（10000bps 全退）。
     */
    public void markCanceled(String trialNo, int refundRatioBps) {
        TrialLesson trial = findByTrialNo(trialNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "试课不存在：" + trialNo));
        TrialStates.assertTransition(trial.status(), TrialStates.CANCELED);
        int rows = jdbcTemplate.update("""
                UPDATE trial_lesson
                SET status = ?, refund_ratio_bps = ?, version = version + 1
                WHERE trial_no = ? AND status = ?
                """, TrialStates.CANCELED.name(), refundRatioBps, trialNo, trial.status().name());
        if (rows == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "试课状态已被并发处理：" + trialNo);
        }
    }

    // ---------------------------------------------------------------- helpers

    private static Optional<TrialLesson> first(List<TrialLesson> rows) {
        return rows.stream().findFirst();
    }

    private static Integer readNullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
