package com.dianshi.common.audit;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * audit_log 只追加：本类只提供 INSERT，数据库账号亦被禁止 UPDATE/DELETE。
 */
@Repository
public class AuditLogWriter {

    private static final String INSERT_SQL = """
            INSERT INTO audit_log
                (actor_account_id, actor_role, action, target_no, `before`, `after`, reason, created_at)
            VALUES (?, ?, ?, ?, CAST(? AS JSON), CAST(? AS JSON), ?, ?)
            """;

    private final JdbcTemplate jdbcTemplate;

    public AuditLogWriter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void append(Long actorAccountId,
                       String actorRole,
                       String action,
                       String targetNo,
                       String beforeJson,
                       String afterJson,
                       String reason) {
        jdbcTemplate.update(INSERT_SQL,
                actorAccountId,
                actorRole,
                action,
                targetNo,
                beforeJson,
                afterJson,
                reason,
                Timestamp.from(Instant.now()));
    }
}
