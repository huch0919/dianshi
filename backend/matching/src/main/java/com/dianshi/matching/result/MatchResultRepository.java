package com.dianshi.matching.result;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

import com.dianshi.matching.reason.MatchReason;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * match_result 表 JDBC 仓储（T027）。
 * <ul>
 *   <li>reasons JSON 列经 Jackson 序列化写入、反序列化读出；</li>
 *   <li>只提供 insert 与 status 按 from→to 白名单的乐观推进，<b>不存在任何修改
 *       reasons/total_score/credit_score_used/weights_version 的方法</b>（data-model §4：
 *       写后不可改，保证排序证据可复现）；</li>
 *   <li>uk_match_teacher (match_no, teacher_id) 冲突抛 DuplicateKeyException。</li>
 * </ul>
 */
@Repository
public class MatchResultRepository {

    private static final String INSERT_SQL = """
            INSERT INTO match_result (match_no, demand_id, demand_version, teacher_id, rank_no,
                                      total_score, credit_score_used, reasons, cold_start,
                                      weights_version, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_SQL = """
            SELECT id, match_no, demand_id, demand_version, teacher_id, rank_no, total_score,
                   credit_score_used, reasons, cold_start, weights_version, status, created_at
            FROM match_result
            """;
    private static final String SELECT_WITH_TEACHER = """
            SELECT m.id, m.match_no, m.demand_id, m.demand_version, m.teacher_id, m.rank_no,
                   m.total_score, m.credit_score_used, m.reasons, m.cold_start, m.weights_version,
                   m.status, m.created_at
            FROM match_result m
            JOIN teacher t ON t.id = m.teacher_id
            """;

    private static final TypeReference<List<MatchReason>> REASON_LIST = new TypeReference<>() {
    };

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public MatchResultRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /** 插入一条候选结果（status 恒为初始 SHOWN 语义由调用方传入），返回自增主键 id。 */
    public long insertMatchResult(MatchResultRecord record) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, record.matchNo());
            ps.setLong(2, record.demandId());
            ps.setInt(3, record.demandVersion());
            ps.setLong(4, record.teacherId());
            ps.setInt(5, record.rankNo());
            ps.setInt(6, record.totalScore());
            ps.setInt(7, record.creditScoreUsed());
            ps.setString(8, toJson(record.reasons()));
            ps.setBoolean(9, record.coldStart());
            ps.setString(10, record.weightsVersion());
            ps.setString(11, record.status().name());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("match_result 插入未返回自增主键");
        }
        return key.longValue();
    }

    /** 同一 matchNo 的全部候选（按 rank_no 升序，追问时取最近一次展示）。 */
    public List<MatchResultRecord> findByMatchNo(String matchNo) {
        return jdbcTemplate.query(SELECT_SQL + " WHERE match_no = ? ORDER BY rank_no", this::mapRow, matchNo);
    }

    /** 追问「为什么推荐他」：matchNo + teacherNo 定位同一快照原样读回。 */
    public Optional<MatchResultRecord> findMatchTeacher(String matchNo, String teacherNo) {
        List<MatchResultRecord> rows = jdbcTemplate.query(
                SELECT_WITH_TEACHER + " WHERE m.match_no = ? AND t.teacher_no = ? ORDER BY m.rank_no LIMIT 1",
                this::mapRow, matchNo, teacherNo);
        return rows.stream().findFirst();
    }

    /**
     * 按 from→to 白名单推进状态（乐观推进：状态已被并发推进则返回 0），返回受影响行数。
     * 白名单外的迁移在写库前即被拒绝。
     */
    public int updateStatus(String matchNo, long teacherId, MatchResultState from, MatchResultState to) {
        MatchResultState.assertTransition(from, to);
        return jdbcTemplate.update(
                "UPDATE match_result SET status = ? WHERE match_no = ? AND teacher_id = ? AND status = ?",
                to.name(), matchNo, teacherId, from.name());
    }

    // ---------------------------------------------------------------- row mapping

    private MatchResultRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new MatchResultRecord(
                rs.getLong("id"),
                rs.getString("match_no"),
                rs.getLong("demand_id"),
                rs.getInt("demand_version"),
                rs.getLong("teacher_id"),
                rs.getInt("rank_no"),
                rs.getInt("total_score"),
                rs.getInt("credit_score_used"),
                readReasons(rs.getString("reasons")),
                rs.getBoolean("cold_start"),
                rs.getString("weights_version"),
                MatchResultState.valueOf(rs.getString("status")),
                createdAt == null ? null : createdAt.toInstant());
    }

    // ---------------------------------------------------------------- helpers

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("匹配理由 JSON 序列化失败", e);
        }
    }

    private List<MatchReason> readReasons(String json) {
        if (json == null) {
            throw new IllegalStateException("match_result.reasons 不允许为空（缺项视为契约违规）");
        }
        try {
            return objectMapper.readValue(json, REASON_LIST);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("匹配理由 JSON 解析失败", e);
        }
    }
}
