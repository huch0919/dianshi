package com.dianshi.identity.pii;

import java.time.Instant;

import javax.sql.DataSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
 * pii_guardian_consent 仓储集成测试：Testcontainers MySQL 8.0.36 + Flyway（classpath:db/pii），
 * 验证 insert 返回自增 id 与 findByConsentRef 回读（含撤销时间与 scope JSON 原样往返）。
 */
@Testcontainers
class GuardianConsentRepositoryTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_pii")
            .withUsername("app_pii")
            .withPassword("app_pii_dev");

    private static JdbcTemplate jdbcTemplate;
    private GuardianConsentRepository repository;

    @BeforeAll
    static void migrateSchema() {
        Flyway.configure()
                .dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/pii")
                .baselineOnMigrate(true)
                .load()
                .migrate();
        DataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        jdbcTemplate = new JdbcTemplate(dataSource);
    }

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM pii_guardian_consent");
        repository = new GuardianConsentRepository(jdbcTemplate);
    }

    @Test
    void insertReturnsGeneratedIdAndFindRoundTrips() throws Exception {
        Instant grantedAt = Instant.parse("2026-12-01T08:30:00Z");
        GuardianConsentRecord record = new GuardianConsentRecord(
                "GC20261201083000000001", "PS-ST0001",
                "{\"policyVersion\":\"pv-2026\",\"confirmed\":true}",
                grantedAt, null, "APP");

        long id = repository.insert(record);
        assertThat(id).as("insert 必须返回自增主键 id").isPositive();

        GuardianConsentRecord loaded = repository.findByConsentRef("GC20261201083000000001").orElseThrow();
        assertThat(loaded.consentRef()).isEqualTo("GC20261201083000000001");
        assertThat(loaded.personRef()).isEqualTo("PS-ST0001");
        // MySQL JSON 列会规范化键序，按语义断言而非原始字符串
        JsonNode scope = new ObjectMapper().readTree(loaded.scopeJson());
        assertThat(scope.get("policyVersion").asText()).isEqualTo("pv-2026");
        assertThat(scope.get("confirmed").asBoolean()).isTrue();
        assertThat(loaded.grantedAt()).isEqualTo(grantedAt);
        assertThat(loaded.revokedAt()).isNull();
        assertThat(loaded.channel()).isEqualTo("APP");

        assertThat(repository.findByConsentRef("GC-MISSING")).isEmpty();
    }

    @Test
    void revokedAtRoundTripsWhenPresent() {
        Instant grantedAt = Instant.parse("2026-12-01T09:00:00Z");
        Instant revokedAt = Instant.parse("2026-12-02T10:15:30.500Z");
        GuardianConsentRecord record = new GuardianConsentRecord(
                "GC20261201090000000002", "PS-ST0002",
                "{\"policyVersion\":\"pv-2026\",\"confirmed\":true}",
                grantedAt, revokedAt, "WEB");

        assertThat(repository.insert(record)).isPositive();

        GuardianConsentRecord loaded = repository.findByConsentRef("GC20261201090000000002").orElseThrow();
        assertThat(loaded.grantedAt()).isEqualTo(grantedAt);
        assertThat(loaded.revokedAt()).isEqualTo(revokedAt);
    }
}
