package com.dianshi.safety.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.safety.audit.SafetyAuditListener;
import com.dianshi.safety.domain.JdbcSafetyEventRepository;
import com.dianshi.safety.domain.SafetyEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T076 验收（MySQL 8.0.36 + Flyway db/domain）：
 * <ul>
 *   <li>求助记录不可删除（DELETE 被触发器拒绝）；</li>
 *   <li>90 天前坐标被清理而事件摘要保留；</li>
 *   <li>求助触发与保留期清理均写入 {@code audit_log}。</li>
 * </ul>
 */
@Testcontainers
class SafetyRetentionTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static JdbcTemplate jdbcTemplate;
    private static JdbcSafetyEventRepository repository;
    private static SafetyAuditListener auditListener;
    private static RetentionJob job;

    @BeforeAll
    static void migrateAndWire() {
        DataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .locations("filesystem:" + domainMigrationsDir())
                .load()
                .migrate();
        jdbcTemplate = new JdbcTemplate(dataSource);
        repository = new JdbcSafetyEventRepository(jdbcTemplate);
        auditListener = new SafetyAuditListener(new AuditLogWriter(jdbcTemplate), MAPPER);
        // 保留期 90 天（构造参数天数字面量，避免依赖 Spring 配置）
        job = new RetentionJob(repository, new com.dianshi.safety.trip.TripPointRepository(jdbcTemplate),
                auditListener, 90);
    }

    @BeforeEach
    void clean() {
        // 两张表均有 BEFORE DELETE 触发器，清库必须用 TRUNCATE
        jdbcTemplate.execute("TRUNCATE TABLE safety_event");
        jdbcTemplate.execute("TRUNCATE TABLE audit_log");
    }

    @Test
    @DisplayName("求助记录不可删除")
    void safetyEventCannotBeDeleted() {
        repository.save(event("SOS-1", NOW));

        assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM safety_event"))
                .as("DELETE safety_event 必须被触发器拒绝")
                .isInstanceOf(DataAccessException.class);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM safety_event", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("90 天前坐标被清理，事件摘要保留；近期记录不受影响")
    void retentionClearsOldCoordinatesButKeepsSummary() {
        Instant oldTriggered = NOW.minus(91, ChronoUnit.DAYS);
        repository.save(event("SOS-OLD", oldTriggered));
        repository.save(event("SOS-RECENT", NOW.minus(10, ChronoUnit.DAYS)));

        int cleared = job.purge(NOW);

        assertThat(cleared).isEqualTo(1);
        SafetyEvent old = repository.findBySosNo("SOS-OLD").orElseThrow();
        assertThat(old.coordinatesPurged()).isTrue();
        assertThat(old.summary()).isEqualTo("一键求助：课上突发状况");
        assertThat(old.status()).isEqualTo(SafetyEvent.Status.TRIGGERED);

        SafetyEvent recent = repository.findBySosNo("SOS-RECENT").orElseThrow();
        assertThat(recent.coordinatesPurged()).isFalse();
        assertThat(recent.latitude()).isEqualTo(39.9042);
    }

    @Test
    @DisplayName("求助触发与保留期清理均写入 audit_log")
    void auditTrailWritten() throws IOException {
        SafetyEvent saved = repository.save(event("SOS-AUDIT", NOW));
        auditListener.sosTriggered(saved);
        job.purge(NOW);

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT action, target_no, `after` FROM audit_log ORDER BY id");
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("action")).isEqualTo("SOS_TRIGGERED");
        assertThat(rows.get(0).get("target_no")).isEqualTo("SOS-AUDIT");
        JsonNode triggered = MAPPER.readTree(String.valueOf(rows.get(0).get("after")));
        assertThat(triggered.path("sos_no").asText()).isEqualTo("SOS-AUDIT");
        assertThat(triggered.path("latitude").asDouble()).isEqualTo(39.9042);

        assertThat(rows.get(1).get("action")).isEqualTo("SAFETY_COORDINATES_PURGED");
        JsonNode purged = MAPPER.readTree(String.valueOf(rows.get(1).get("after")));
        assertThat(purged.path("summary_retained").asBoolean()).isTrue();
    }

    private static SafetyEvent event(String sosNo, Instant triggeredAt) {
        return new SafetyEvent(null, sosNo, "L001", SafetyEvent.EventType.SOS,
                SafetyEvent.Status.TRIGGERED, "一键求助：课上突发状况", 39.9042, 116.4074, triggeredAt);
    }

    /** db/domain 迁移位于 platform-bootstrap 模块源码目录（safety 不依赖 bootstrap）。 */
    private static String domainMigrationsDir() {
        List<String> candidates = List.of(
                "../platform-bootstrap/src/main/resources/db/domain",
                "platform-bootstrap/src/main/resources/db/domain",
                "backend/platform-bootstrap/src/main/resources/db/domain");
        return candidates.stream()
                .filter(candidate -> Files.exists(Path.of(candidate, "V1__idempotency.sql")))
                .findFirst()
                .map(candidate -> Path.of(candidate).toAbsolutePath().normalize().toString())
                .orElseThrow(() -> new IllegalStateException(
                        "未找到 platform-bootstrap 的 db/domain 迁移目录，cwd=" + Path.of("").toAbsolutePath()));
    }
}
