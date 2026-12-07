package com.dianshi.ops.cases;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T112 验收（Testcontainers MySQL 8.0.36 + Flyway db/domain）：
 * 同一退款单未关闭工单复用（不重复补单）；工单带 SLA 截止时间与失败原因；
 * 关闭后再次失败可重新开单。
 */
@Testcontainers
class OpsCaseServiceTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static JdbcTemplate jdbcTemplate;
    private static OpsCaseService service;

    @BeforeAll
    static void bootstrap() {
        DataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .locations("filesystem:" + domainMigrationsDir())
                .load()
                .migrate();
        jdbcTemplate = new JdbcTemplate(dataSource);
        service = new OpsCaseService(jdbcTemplate, 24);
    }

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM ops_case");
    }

    @Test
    void openRefundCompensationReusesOpenCaseAndWritesSla() {
        Instant before = Instant.now();
        String first = service.openRefundCompensation("RF-CASE-1", "INSUFFICIENT_BALANCE");
        String second = service.openRefundCompensation("RF-CASE-1", "TIMEOUT");

        assertThat(second).as("未关闭工单复用，不重复补单").isEqualTo(first);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ops_case", Integer.class)).isEqualTo(1);

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT type, target_no, status, sla_deadline, detail FROM ops_case");
        assertThat(row.get("type")).isEqualTo("REFUND_COMPENSATION");
        assertThat(row.get("target_no")).isEqualTo("RF-CASE-1");
        assertThat(row.get("status")).isEqualTo("OPEN");
        assertThat(String.valueOf(row.get("detail"))).contains("INSUFFICIENT_BALANCE");

        Instant slaDeadline = ((java.time.LocalDateTime) row.get("sla_deadline"))
                .toInstant(java.time.ZoneOffset.UTC);
        assertThat(Duration.between(before, slaDeadline)).isBetween(Duration.ofHours(23), Duration.ofHours(25));
    }

    @Test
    void closedCaseAllowsNewCompensationCase() {
        String first = service.openRefundCompensation("RF-CASE-2", "INSUFFICIENT_BALANCE");
        jdbcTemplate.update("UPDATE ops_case SET status = 'CLOSED' WHERE case_no = ?", first);

        String second = service.openRefundCompensation("RF-CASE-2", "INSUFFICIENT_BALANCE");

        assertThat(second).isNotEqualTo(first);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ops_case", Integer.class)).isEqualTo(2);
    }

    @Test
    void differentTargetsGetSeparateCases() {
        String one = service.openRefundCompensation("RF-CASE-3", "FAIL");
        String two = service.openRefundCompensation("RF-CASE-4", "FAIL");

        assertThat(two).isNotEqualTo(one);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ops_case", Integer.class)).isEqualTo(2);
    }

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
