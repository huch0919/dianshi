package com.dianshi.demand.student;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * student_profile 表 JDBC 仓储。
 * <ul>
 *   <li>insert 时按 grade_band 派生 minor_flag（不采集出生日期），未成年人且 consent_ref
 *       为空直接拒绝（{@link ErrorCode#MINOR_CONSENT_REQUIRED}），与 DemandService 的
 *       前置校验构成双保险；</li>
 *   <li>DATETIME(3) 统一按 UTC 语义读写；status/consent_ref 空缺时由数据库默认值填充。</li>
 * </ul>
 */
@Repository
public class StudentProfileRepository {

    private static final String INSERT_SQL = """
            INSERT INTO student_profile (student_no, guardian_account_id, person_ref, nickname,
                                         grade_band, grade_year, minor_flag, consent_ref, status)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_SQL = """
            SELECT id, student_no, guardian_account_id, person_ref, nickname, grade_band,
                   grade_year, minor_flag, consent_ref, status, created_at
            FROM student_profile
            """;

    private static final RowMapper<StudentProfile> ROW_MAPPER = (rs, rowNum) -> new StudentProfile(
            rs.getLong("id"),
            rs.getString("student_no"),
            rs.getLong("guardian_account_id"),
            rs.getString("person_ref"),
            rs.getString("nickname"),
            rs.getString("grade_band"),
            rs.getString("grade_year"),
            rs.getBoolean("minor_flag"),
            rs.getString("consent_ref"),
            rs.getString("status"),
            toInstant(rs.getTimestamp("created_at")));

    private final JdbcTemplate jdbcTemplate;

    public StudentProfileRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 新建学生档案，返回自增主键 id；uk_student_no 冲突由数据库拒绝（DuplicateKeyException）。 */
    public long insert(StudentProfile profile) {
        boolean minorFlag = StudentProfile.isMinor(profile.gradeBand());
        if (minorFlag && (profile.consentRef() == null || profile.consentRef().isBlank())) {
            throw new BusinessException(ErrorCode.MINOR_CONSENT_REQUIRED,
                    "未成年人建档缺少监护人同意：" + profile.studentNo());
        }
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, profile.studentNo());
            ps.setLong(2, profile.guardianAccountId());
            ps.setString(3, profile.personRef());
            ps.setString(4, profile.nickname());
            ps.setString(5, profile.gradeBand());
            if (profile.gradeYear() == null) {
                ps.setNull(6, Types.VARCHAR);
            } else {
                ps.setString(6, profile.gradeYear());
            }
            ps.setBoolean(7, minorFlag);
            if (profile.consentRef() == null) {
                ps.setNull(8, Types.VARCHAR);
            } else {
                ps.setString(8, profile.consentRef());
            }
            ps.setString(9, profile.status() == null ? "ACTIVE" : profile.status());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("student_profile 插入未返回自增主键");
        }
        return key.longValue();
    }

    public Optional<StudentProfile> findByStudentNo(String studentNo) {
        List<StudentProfile> rows =
                jdbcTemplate.query(SELECT_SQL + " WHERE student_no = ?", ROW_MAPPER, studentNo);
        return rows.stream().findFirst();
    }

    public Optional<StudentProfile> findById(long id) {
        List<StudentProfile> rows =
                jdbcTemplate.query(SELECT_SQL + " WHERE id = ?", ROW_MAPPER, id);
        return rows.stream().findFirst();
    }

    /** 监护人名下全部学生档案（导出端口使用，T102）。 */
    public List<StudentProfile> listByGuardianAccountId(long guardianAccountId) {
        return jdbcTemplate.query(SELECT_SQL + " WHERE guardian_account_id = ? ORDER BY id",
                ROW_MAPPER, guardianAccountId);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
