package com.dianshi.catalog.domain;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * teacher / application_record 仓储（JdbcTemplate 直查，不使用 JPA/MyBatis）。
 * <ul>
 *   <li>JSON 列经 Jackson 序列化为字符串写入、反序列化读出；</li>
 *   <li>POINT 列以 {@code ST_SRID(Point(?, ?), 4326)} 写入（经度在前）；MySQL 对 SRID 4326
 *       按纬度优先轴序存储，读取时 ST_X=纬度、ST_Y=经度；</li>
 *   <li>DATETIME(3) 统一按 UTC 语义读写；插入时空缺列交由数据库默认值填充；</li>
 *   <li>更新通过 {@code version = version + 1} 与 {@code WHERE version = ?} 做乐观锁。</li>
 * </ul>
 */
@Repository
public class TeacherRepository {

    private static final String TEACHER_SELECT = """
            SELECT teacher_no, account_id, display_name, real_name_ref, subject_codes, grade_band,
                   style_tags, teach_years, verify_status, verify_at, cert_expire_at, price_per_lesson,
                   online_enabled, radius_m,
                   ST_X(base_location) AS base_lat, ST_Y(base_location) AS base_lon,
                   credit_score, fee_tier, availability, status, version
            FROM teacher
            """;

    private static final String APPLICATION_SELECT = """
            SELECT application_no, account_id, teacher_no, education, teach_years, certificates,
                   real_name_ref, status, reject_reasons, submitted_at, reviewed_at, reviewed_by
            FROM application_record
            """;

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<Map<String, Object>>> MAP_LIST = new TypeReference<>() {
    };

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public TeacherRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    // ---------------------------------------------------------------- teacher

    /**
     * 新建教师档案：非空字段才参与写入，空缺列由数据库默认值填充
     * （verify_status=PENDING、credit_score=600、fee_tier=T1、status=ACTIVE、JSON 列为空数组）。
     * version 由数据库初始化为 0；uk_account/uk_teacher_no 冲突时抛 DuplicateKeyException。
     */
    public void insert(Teacher teacher) {
        List<String> columns = new ArrayList<>();
        List<String> placeholders = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        add(columns, placeholders, params, "teacher_no", "?", teacher.teacherNo());
        add(columns, placeholders, params, "account_id", "?", teacher.accountId());
        add(columns, placeholders, params, "display_name", "?", teacher.displayName());
        add(columns, placeholders, params, "real_name_ref", "?", teacher.realNameRef());
        if (teacher.subjectCodes() != null) {
            add(columns, placeholders, params, "subject_codes", "?", toJson(teacher.subjectCodes()));
        }
        add(columns, placeholders, params, "grade_band", "?", teacher.gradeBand());
        if (teacher.styleTags() != null) {
            add(columns, placeholders, params, "style_tags", "?", toJson(teacher.styleTags()));
        }
        add(columns, placeholders, params, "teach_years", "?", teacher.teachYears());
        if (teacher.verifyStatus() != null) {
            add(columns, placeholders, params, "verify_status", "?", teacher.verifyStatus().name());
        }
        if (teacher.verifyAt() != null) {
            add(columns, placeholders, params, "verify_at", "?", toTimestamp(teacher.verifyAt()));
        }
        if (teacher.certExpireAt() != null) {
            add(columns, placeholders, params, "cert_expire_at", "?", teacher.certExpireAt());
        }
        add(columns, placeholders, params, "price_per_lesson", "?", teacher.pricePerLesson());
        if (teacher.onlineEnabled() != null) {
            add(columns, placeholders, params, "online_enabled", "?", teacher.onlineEnabled());
        }
        if (teacher.radiusM() != null) {
            add(columns, placeholders, params, "radius_m", "?", teacher.radiusM());
        }
        if (teacher.baseLat() != null && teacher.baseLon() != null) {
            add(columns, placeholders, params, "base_location", "ST_SRID(Point(?, ?), 4326)",
                    teacher.baseLon(), teacher.baseLat());
        }
        if (teacher.creditScore() != null) {
            add(columns, placeholders, params, "credit_score", "?", teacher.creditScore());
        }
        if (teacher.feeTier() != null) {
            add(columns, placeholders, params, "fee_tier", "?", teacher.feeTier());
        }
        if (teacher.availability() != null) {
            add(columns, placeholders, params, "availability", "?", toJson(teacher.availability()));
        }
        if (teacher.status() != null) {
            add(columns, placeholders, params, "status", "?", teacher.status());
        }
        String sql = "INSERT INTO teacher (" + String.join(", ", columns)
                + ") VALUES (" + String.join(", ", placeholders) + ")";
        jdbcTemplate.update(sql, params.toArray());
    }

    public Optional<Teacher> findByTeacherNo(String teacherNo) {
        return first(jdbcTemplate.query(TEACHER_SELECT + " WHERE teacher_no = ?", this::mapTeacher, teacherNo));
    }

    /** 追加只读查询（T028 匹配落库需 teacher 主键；Teacher record 不含自增 id）。 */
    public Optional<Long> findIdByTeacherNo(String teacherNo) {
        List<Long> ids = jdbcTemplate.query(
                "SELECT id FROM teacher WHERE teacher_no = ?", (rs, rowNum) -> rs.getLong("id"), teacherNo);
        return first(ids);
    }

    /** 追加只读查询（T056 完课归属校验需按当前账号定位 teacher 主键）。 */
    public Optional<Long> findIdByAccountId(long accountId) {
        List<Long> ids = jdbcTemplate.query(
                "SELECT id FROM teacher WHERE account_id = ?", (rs, rowNum) -> rs.getLong("id"), accountId);
        return first(ids);
    }

    public Optional<Teacher> findByAccountId(long accountId) {
        return first(jdbcTemplate.query(TEACHER_SELECT + " WHERE account_id = ?", this::mapTeacher, accountId));
    }

    /**
     * 更新档案可编辑字段（styleTags/availability/pricePerLesson/onlineEnabled/radiusM/baseLat/baseLon），
     * 以 expectedVersion 乐观锁定（WHERE version = ?），成功则 version + 1。返回受影响行数。
     * baseLat/baseLon 同为 null 时清空基准点。
     */
    public int updateProfile(String teacherNo,
                             List<String> styleTags,
                             List<Map<String, Object>> availability,
                             long pricePerLesson,
                             boolean onlineEnabled,
                             Integer radiusM,
                             Double baseLat,
                             Double baseLon,
                             long expectedVersion) {
        return jdbcTemplate.update("""
                UPDATE teacher
                SET style_tags = ?, availability = ?, price_per_lesson = ?, online_enabled = ?,
                    radius_m = ?, base_location = ST_SRID(Point(?, ?), 4326), version = version + 1
                WHERE teacher_no = ? AND version = ?
                """,
                toJson(styleTags), toJson(availability), pricePerLesson, onlineEnabled, radiusM,
                baseLon, baseLat, teacherNo, expectedVersion);
    }

    /**
     * 按 from 条件推进审核状态（乐观推进：状态已被并发推进则返回 0），返回受影响行数。
     */
    public int updateVerifyStatus(String teacherNo, Teacher.VerifyStatus from, Teacher.VerifyStatus to,
                                  Instant verifyAt, LocalDate certExpireAt) {
        return jdbcTemplate.update("""
                UPDATE teacher
                SET verify_status = ?, verify_at = ?, cert_expire_at = ?, version = version + 1
                WHERE teacher_no = ? AND verify_status = ?
                """,
                to.name(), toTimestamp(verifyAt), certExpireAt, teacherNo, from.name());
    }

    /** 资质到期扫描：cert_expire_at 早于 today 的 APPROVED 教师。 */
    public List<Teacher> listExpiredBefore(LocalDate today) {
        return jdbcTemplate.query(
                TEACHER_SELECT + " WHERE verify_status = 'APPROVED' AND cert_expire_at < ? ORDER BY cert_expire_at",
                this::mapTeacher, today);
    }

    // ---------------------------------------------------------------- application_record

    /** 新建入驻申请：非空字段才参与写入，status 空缺时由数据库默认 PENDING。 */
    public void insertApplication(ApplicationRecord application) {
        List<String> columns = new ArrayList<>();
        List<String> placeholders = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        add(columns, placeholders, params, "application_no", "?", application.applicationNo());
        add(columns, placeholders, params, "account_id", "?", application.accountId());
        if (application.teacherNo() != null) {
            add(columns, placeholders, params, "teacher_no", "?", application.teacherNo());
        }
        if (application.education() != null) {
            add(columns, placeholders, params, "education", "?", application.education());
        }
        if (application.teachYears() != null) {
            add(columns, placeholders, params, "teach_years", "?", application.teachYears());
        }
        if (application.certificates() != null) {
            add(columns, placeholders, params, "certificates", "?", toJson(application.certificates()));
        }
        if (application.realNameRef() != null) {
            add(columns, placeholders, params, "real_name_ref", "?", application.realNameRef());
        }
        if (application.status() != null) {
            add(columns, placeholders, params, "status", "?", application.status());
        }
        if (application.rejectReasons() != null) {
            add(columns, placeholders, params, "reject_reasons", "?", toJson(application.rejectReasons()));
        }
        add(columns, placeholders, params, "submitted_at", "?", toTimestamp(application.submittedAt()));
        if (application.reviewedAt() != null) {
            add(columns, placeholders, params, "reviewed_at", "?", toTimestamp(application.reviewedAt()));
        }
        if (application.reviewedBy() != null) {
            add(columns, placeholders, params, "reviewed_by", "?", application.reviewedBy());
        }
        String sql = "INSERT INTO application_record (" + String.join(", ", columns)
                + ") VALUES (" + String.join(", ", placeholders) + ")";
        jdbcTemplate.update(sql, params.toArray());
    }

    public Optional<ApplicationRecord> findApplicationByNo(String applicationNo) {
        return first(jdbcTemplate.query(
                APPLICATION_SELECT + " WHERE application_no = ?", this::mapApplication, applicationNo));
    }

    public Optional<ApplicationRecord> findLatestApplicationByAccountId(long accountId) {
        return first(jdbcTemplate.query(
                APPLICATION_SELECT + " WHERE account_id = ? ORDER BY submitted_at DESC, id DESC LIMIT 1",
                this::mapApplication, accountId));
    }

    /** 追加查询（T021 运营待审清单）：按状态取入驻申请，最新提交在前。 */
    public List<ApplicationRecord> selectApplicationsByStatus(String status) {
        return jdbcTemplate.query(
                APPLICATION_SELECT + " WHERE status = ? ORDER BY submitted_at DESC, id DESC LIMIT 200",
                this::mapApplication, status);
    }

    /** 更新申请审核结论（状态 + 驳回原因 + 审核人/时间）。 */
    public int updateApplicationStatus(String applicationNo, String status, List<String> rejectReasons,
                                       Instant reviewedAt, Long reviewedBy) {
        return jdbcTemplate.update("""
                UPDATE application_record
                SET status = ?, reject_reasons = ?, reviewed_at = ?, reviewed_by = ?, version = version + 1
                WHERE application_no = ?
                """,
                status, toJson(rejectReasons), toTimestamp(reviewedAt), reviewedBy, applicationNo);
    }

    // ---------------------------------------------------------------- row mapping

    private Teacher mapTeacher(ResultSet rs, int rowNum) throws SQLException {
        return new Teacher(
                rs.getString("teacher_no"),
                rs.getLong("account_id"),
                rs.getString("display_name"),
                rs.getString("real_name_ref"),
                readJson(rs.getString("subject_codes"), STRING_LIST),
                rs.getString("grade_band"),
                readJson(rs.getString("style_tags"), STRING_LIST),
                rs.getInt("teach_years"),
                Teacher.VerifyStatus.valueOf(rs.getString("verify_status")),
                toInstant(rs.getTimestamp("verify_at")),
                rs.getObject("cert_expire_at", LocalDate.class),
                rs.getLong("price_per_lesson"),
                rs.getBoolean("online_enabled"),
                readNullableInt(rs, "radius_m"),
                rs.getObject("base_lat", Double.class),
                rs.getObject("base_lon", Double.class),
                rs.getInt("credit_score"),
                rs.getString("fee_tier"),
                readJson(rs.getString("availability"), MAP_LIST),
                rs.getString("status"),
                rs.getLong("version"));
    }

    private ApplicationRecord mapApplication(ResultSet rs, int rowNum) throws SQLException {
        return new ApplicationRecord(
                rs.getString("application_no"),
                rs.getLong("account_id"),
                rs.getString("teacher_no"),
                rs.getString("education"),
                rs.getObject("teach_years", Integer.class),
                readJson(rs.getString("certificates"), MAP_LIST),
                rs.getString("real_name_ref"),
                rs.getString("status"),
                readJson(rs.getString("reject_reasons"), STRING_LIST),
                toInstant(rs.getTimestamp("submitted_at")),
                toInstant(rs.getTimestamp("reviewed_at")),
                rs.getObject("reviewed_by", Long.class));
    }

    // ---------------------------------------------------------------- helpers

    private static <T> Optional<T> first(List<T> rows) {
        return rows.stream().findFirst();
    }

    private static void add(List<String> columns, List<String> placeholders, List<Object> params,
                            String column, String placeholder, Object... values) {
        columns.add(column);
        placeholders.add(placeholder);
        Collections.addAll(params, values);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    private <T> T readJson(String json, TypeReference<T> type) {
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 解析失败", e);
        }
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
