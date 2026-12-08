package com.dianshi.demand.demand;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * demand_profile 表 JDBC 仓储（版本化）。
 * <ul>
 *   <li>JSON 列（weak_subjects/personality_tags/time_slots）经 Jackson 序列化为字符串写入、
 *       反序列化读出；</li>
 *   <li>insertNewVersion 只插入（active 恒为 1，当前版本语义由 deactivateOlder 保证）；
 *       uk_student_version 冲突抛 DuplicateKeyException；</li>
 *   <li>禁止 UPDATE 覆盖历史，deactivateOlder 仅将旧版本 active 置 0。</li>
 * </ul>
 */
@Repository
public class DemandProfileRepository {

    private static final String INSERT_SQL = """
            INSERT INTO demand_profile (demand_no, student_id, version, weak_subjects, personality_tags,
                                        learning_goal, budget_min, budget_max, time_slots, mode,
                                        location_ref, active, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_SQL = """
            SELECT id, demand_no, student_id, version, weak_subjects, personality_tags, learning_goal,
                   budget_min, budget_max, time_slots, mode, location_ref, active, status, created_at
            FROM demand_profile
            """;

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<Map<String, Object>>> MAP_LIST = new TypeReference<>() {
    };

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public DemandProfileRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /** 插入新版本并返回自增主键 id；active 恒为 1（旧版本经 deactivateOlder 置 0）。 */
    public long insertNewVersion(DemandProfile demand) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, demand.demandNo());
            ps.setLong(2, demand.studentId());
            ps.setInt(3, demand.version());
            ps.setString(4, toJson(demand.weakSubjects()));
            ps.setString(5, toJson(demand.personalityTags()));
            ps.setString(6, demand.learningGoal());
            ps.setLong(7, demand.budgetMin());
            ps.setLong(8, demand.budgetMax());
            ps.setString(9, toJson(demand.timeSlots()));
            ps.setString(10, demand.mode());
            if (demand.locationRef() == null) {
                ps.setNull(11, Types.VARCHAR);
            } else {
                ps.setString(11, demand.locationRef());
            }
            ps.setBoolean(12, true);
            ps.setString(13, demand.status() == null ? "ACTIVE" : demand.status());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("demand_profile 插入未返回自增主键");
        }
        return key.longValue();
    }

    /** 将该学生 version 早于 keepVersion 的有效版本置 active=0，返回受影响行数。 */
    public int deactivateOlder(long studentId, int keepVersion) {
        return jdbcTemplate.update("""
                UPDATE demand_profile
                SET active = 0
                WHERE student_id = ? AND version < ? AND active = 1
                """, studentId, keepVersion);
    }

    /** 学生的当前有效版本（idx_student_active）。 */
    public Optional<DemandProfile> findActiveByStudentId(long studentId) {
        List<DemandProfile> rows = jdbcTemplate.query(
                SELECT_SQL + " WHERE student_id = ? AND active = 1 ORDER BY version DESC LIMIT 1",
                this::mapDemand, studentId);
        return rows.stream().findFirst();
    }

    /** 学生的全部需求版本（导出端口使用，T102）。 */
    public List<DemandProfile> findAllByStudentId(long studentId) {
        return jdbcTemplate.query(
                SELECT_SQL + " WHERE student_id = ? ORDER BY version", this::mapDemand, studentId);
    }

    /** 需求版本链的最新版本（含已失效，供更新定位）。 */
    public Optional<DemandProfile> findByDemandNoLatest(String demandNo) {
        List<DemandProfile> rows = jdbcTemplate.query(
                SELECT_SQL + " WHERE demand_no = ? ORDER BY version DESC LIMIT 1",
                this::mapDemand, demandNo);
        return rows.stream().findFirst();
    }

    /**
     * 监护人名下每个学生的当前有效需求（active=1），供家长端选择已建档需求发起匹配。
     * join student_profile 取 student_no/grade_band/minor_flag，按 demand_no 稳定排序。
     */
    public List<DemandSummary> listActiveByGuardian(long guardianAccountId) {
        return jdbcTemplate.query("""
                SELECT d.demand_no, d.version, d.weak_subjects, d.mode,
                       s.student_no, s.grade_band, s.minor_flag
                FROM demand_profile d
                JOIN student_profile s ON s.id = d.student_id
                WHERE s.guardian_account_id = ? AND d.active = 1
                ORDER BY d.demand_no
                """,
                (rs, rowNum) -> new DemandSummary(
                        rs.getString("demand_no"),
                        rs.getString("student_no"),
                        rs.getString("grade_band"),
                        readJson(rs, "weak_subjects", STRING_LIST),
                        rs.getString("mode"),
                        rs.getInt("version"),
                        rs.getBoolean("minor_flag")),
                guardianAccountId);
    }

    /** 该学生累计版本行数（创建新版本时顺延版本号，保证 uk_student_version 不冲突）。 */
    public long countByStudentId(long studentId) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM demand_profile WHERE student_id = ?", Long.class, studentId);
        return count == null ? 0 : count;
    }

    // ---------------------------------------------------------------- row mapping

    private DemandProfile mapDemand(ResultSet rs, int rowNum) throws SQLException {
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new DemandProfile(
                rs.getLong("id"),
                rs.getString("demand_no"),
                rs.getLong("student_id"),
                rs.getInt("version"),
                readJson(rs, "weak_subjects", STRING_LIST),
                readJson(rs, "personality_tags", STRING_LIST),
                rs.getString("learning_goal"),
                rs.getLong("budget_min"),
                rs.getLong("budget_max"),
                readJson(rs, "time_slots", MAP_LIST),
                rs.getString("mode"),
                rs.getString("location_ref"),
                rs.getBoolean("active"),
                rs.getString("status"),
                createdAt == null ? null : createdAt.toInstant());
    }

    // ---------------------------------------------------------------- helpers

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? List.of() : value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    private <T> T readJson(ResultSet rs, String column, TypeReference<T> type) throws SQLException {
        String json = rs.getString(column);
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 解析失败：" + column, e);
        }
    }
}
