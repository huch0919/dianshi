package com.dianshi.ops.export;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * 导出任务 JDBC 仓储（T090）。
 */
@Repository
public class JdbcExportTaskRepository implements ExportTaskRepository {

    private static final String INSERT_SQL = """
            INSERT INTO export_task
                (task_no, subject_no, subject_type, includes, status, file_digest, download_token,
                 created_at, expires_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_SQL = """
            SELECT id, task_no, subject_no, subject_type, includes, status, file_digest,
                   download_token, created_at, expires_at
            FROM export_task
            WHERE task_no = ?
            """;

    private static final RowMapper<ExportTask> MAPPER = (rs, rowNum) -> new ExportTask(
            rs.getLong("id"),
            rs.getString("task_no"),
            rs.getString("subject_no"),
            rs.getString("subject_type"),
            splitIncludes(rs.getString("includes")),
            rs.getString("status"),
            rs.getString("file_digest"),
            rs.getString("download_token"),
            toInstant(rs.getTimestamp("created_at")),
            toInstant(rs.getTimestamp("expires_at")));

    private final JdbcTemplate jdbcTemplate;

    public JdbcExportTaskRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public ExportTask save(ExportTask task) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, task.taskNo());
            ps.setString(2, task.subjectNo());
            ps.setString(3, task.subjectType());
            ps.setString(4, String.join(",", task.includes()));
            ps.setString(5, task.status());
            ps.setString(6, task.fileDigest());
            ps.setString(7, task.downloadToken());
            ps.setTimestamp(8, Timestamp.from(task.createdAt()));
            ps.setTimestamp(9, Timestamp.from(task.expiresAt()));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return new ExportTask(key == null ? task.id() : key.longValue(), task.taskNo(), task.subjectNo(),
                task.subjectType(), task.includes(), task.status(), task.fileDigest(),
                task.downloadToken(), task.createdAt(), task.expiresAt());
    }

    @Override
    public Optional<ExportTask> findByTaskNo(String taskNo) {
        return jdbcTemplate.query(SELECT_SQL, MAPPER, taskNo).stream().findFirst();
    }

    private static List<String> splitIncludes(String includes) {
        if (includes == null || includes.isBlank()) {
            return List.of();
        }
        return Arrays.stream(includes.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
