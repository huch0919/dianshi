package com.dianshi.demand.visibility;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * subject_visibility 表 JDBC 仓储（T074）。
 * 唯一键 (subject_code, grade_band, region) 保证同一作用域只有一条规则，
 * 写入使用 ON DUPLICATE KEY UPDATE 实现「改配置不发版」。
 */
@Repository
public class SubjectVisibilityRepository {

    private static final String SELECT_SQL = """
            SELECT subject_code, grade_band, region, visible, updated_by, updated_at
            FROM subject_visibility
            ORDER BY subject_code, grade_band, region
            """;
    private static final String UPSERT_SQL = """
            INSERT INTO subject_visibility (subject_code, grade_band, region, visible, updated_by, updated_at)
            VALUES (?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE visible = VALUES(visible),
                                    updated_by = VALUES(updated_by),
                                    updated_at = VALUES(updated_at)
            """;

    private final JdbcTemplate jdbcTemplate;

    public SubjectVisibilityRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<SubjectVisibilityEntry> findAll() {
        return jdbcTemplate.query(SELECT_SQL, (rs, rowNum) -> new SubjectVisibilityEntry(
                rs.getString("subject_code"),
                rs.getString("grade_band"),
                rs.getString("region"),
                rs.getInt("visible") == 1,
                rs.getObject("updated_by") == null ? null : rs.getLong("updated_by"),
                toInstant(rs.getTimestamp("updated_at"))));
    }

    public void upsert(SubjectVisibilityEntry entry, Instant now) {
        jdbcTemplate.update(UPSERT_SQL,
                entry.subjectCode(),
                entry.gradeBand(),
                entry.region(),
                entry.visible() ? 1 : 0,
                entry.updatedBy(),
                Timestamp.from(now));
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
