package com.dianshi.bootstrap;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.common.idempotency.IdempotencyRecord;
import com.dianshi.common.idempotency.JdbcIdempotencyRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 真库验收（T004/T005/T007）：仅在显式注入 CI_DB_HOST 时执行。
 * 覆盖唯一约束、审计只追加触发器、账号跨库越权三类只能用真实 MySQL 证明的行为。
 */
@EnabledIfEnvironmentVariable(named = "CI_DB_HOST", matches = ".+")
class RealDatabaseAcceptanceTest {

    private static final String HOST = System.getenv("CI_DB_HOST");

    private static JdbcTemplate template(String database, String user, String password) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("com.mysql.cj.jdbc.Driver");
        dataSource.setUrl("jdbc:mysql://" + HOST + ":3306/" + database
                + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        dataSource.setUsername(user);
        dataSource.setPassword(password);
        return new JdbcTemplate(dataSource);
    }

    @Test
    void t004IdempotencyKeyUniquenessIsEnforcedByDatabase() {
        JdbcTemplate domain = template("ds_domain", "app_domain", "app_domain_dev");
        JdbcIdempotencyRepository repository = new JdbcIdempotencyRepository(domain);
        String key = "IT-" + UUID.randomUUID();
        try {
            assertThat(repository.insert(new IdempotencyRecord(key, "ORDER", "hash-a", null, Instant.now())))
                    .isTrue();
            assertThat(repository.insert(new IdempotencyRecord(key, "ORDER", "hash-b", null, Instant.now())))
                    .as("uk_idem 必须拒绝重复幂等键")
                    .isFalse();

            Integer rows = domain.queryForObject(
                    "SELECT COUNT(*) FROM idempotency_record WHERE idem_key = ?", Integer.class, key);
            assertThat(rows).isEqualTo(1);

            assertThat(repository.markSucceeded(key, "result-ref-1")).isEqualTo(1);
            IdempotencyRecord stored = repository.find(key).orElseThrow();
            assertThat(stored.requestHash()).isEqualTo("hash-a");
            assertThat(stored.finished()).isTrue();
        } finally {
            domain.update("DELETE FROM idempotency_record WHERE idem_key = ?", key);
        }
    }

    @Test
    void t005AuditLogIsAppendOnlyAtDatabaseLevel() {
        JdbcTemplate domain = template("ds_domain", "app_domain", "app_domain_dev");
        new AuditLogWriter(domain).append(7L, "OPS", "IT_AUDIT", "T-IT-1",
                "{\"status\":\"PENDING\"}", "{\"status\":\"REJECTED\"}", "真库触发器验收");

        List<Long> ids = domain.queryForList(
                "SELECT id FROM audit_log WHERE action = 'IT_AUDIT' ORDER BY id DESC LIMIT 1", Long.class);
        assertThat(ids).hasSize(1);
        Long id = ids.get(0);

        assertThat(domain.queryForObject(
                "SELECT JSON_VALID(`before`) AND JSON_VALID(`after`) FROM audit_log WHERE id = ?",
                Boolean.class, id)).isTrue();

        assertThatThrownBy(() -> domain.update("UPDATE audit_log SET reason = 'tampered' WHERE id = ?", id))
                .as("audit_log 禁止 UPDATE")
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> domain.update("DELETE FROM audit_log WHERE id = ?", id))
                .as("audit_log 禁止 DELETE")
                .isInstanceOf(DataAccessException.class);

        assertThat(domain.queryForObject("SELECT COUNT(*) FROM audit_log WHERE id = ?", Integer.class, id))
                .isEqualTo(1);
    }

    @Test
    void t007CrossDatabaseQueryIsDeniedForDomainAccount() {
        JdbcTemplate settlement = template("ds_settlement", "app_settlement", "app_settlement_dev");
        settlement.execute("""
                CREATE TABLE IF NOT EXISTS settlement_probe (
                    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                    note VARCHAR(32) NOT NULL,
                    created_at DATETIME(3) NOT NULL,
                    PRIMARY KEY (id)
                ) ENGINE = InnoDB
                """);
        settlement.update("INSERT INTO settlement_probe (note, created_at) VALUES (?, ?)",
                "probe", Timestamp.from(Instant.now()));

        try {
            JdbcTemplate domain = template("ds_domain", "app_domain", "app_domain_dev");
            assertThatThrownBy(() -> domain.queryForList("SELECT * FROM ds_settlement.settlement_probe"))
                    .as("app_domain 不得读取 ds_settlement")
                    .isInstanceOf(DataAccessException.class);
        } finally {
            settlement.execute("DROP TABLE IF EXISTS settlement_probe");
        }
    }
}
