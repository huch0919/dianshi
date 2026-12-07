package com.dianshi.reputation.credit;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T070 验收（Testcontainers MySQL 8.0.36 + Flyway db/domain）：
 * <ul>
 *   <li>{@code credit_event} / {@code credit_snapshot} 表迁移可应用；</li>
 *   <li>按 {@code occurred_at} 回放某日分值 = 库中当时快照值 + 其后事件 delta；</li>
 *   <li>{@code UPDATE/DELETE credit_event} 被数据库触发器拒绝（append-only）；</li>
 *   <li>{@code uk_source_type} 冲突时第二次写入失败（同一事实不重复计分）。</li>
 * </ul>
 */
@Testcontainers
class JdbcCreditLedgerRepositoryTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            // V2/V14 的 append-only 触发器需要放开 binlog 限制
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static final Instant BASE = Instant.parse("2026-06-15T00:00:00Z");

    private static JdbcTemplate jdbcTemplate;
    private static JdbcCreditLedgerRepository repository;
    private static CreditLedger ledger;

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
        repository = new JdbcCreditLedgerRepository(jdbcTemplate);
        ledger = new CreditLedger(repository);
    }

    @BeforeEach
    void cleanTables() {
        // credit_event 的 BEFORE DELETE 触发器拦截 DELETE，清库用 TRUNCATE（不触发触发器）
        jdbcTemplate.execute("TRUNCATE TABLE credit_event");
        jdbcTemplate.execute("TRUNCATE TABLE credit_snapshot");
    }

    @Test
    void appendThenQueryOrdersByOccurredAtAndRejectsDuplicateFact() {
        repository.appendEvent(event("CE1", "L001", CreditEvent.CreditEventType.LESSON_DONE, 10, BASE));
        repository.appendEvent(event("CE2", "RV001", CreditEvent.CreditEventType.REVIEW_BAD, -5,
                BASE.plus(1, ChronoUnit.DAYS)));

        List<CreditEvent> events = repository.findEventsByTeacher(777L, Instant.EPOCH, BASE.plus(2, ChronoUnit.DAYS));
        assertThat(events).extracting(CreditEvent::eventNo).containsExactly("CE1", "CE2");
        assertThat(events.get(0).id()).isPositive();

        assertThatThrownBy(() -> repository.appendEvent(
                event("CE3", "L001", CreditEvent.CreditEventType.LESSON_DONE, 10, BASE)))
                .as("uk_source_type 冲突：同一事实不重复计分")
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    void replayAtTimeEqualsSnapshotPlusFollowingEvents() {
        // 快照前：+10 / +5；快照时点：15
        repository.appendEvent(event("CE1", "L001", CreditEvent.CreditEventType.LESSON_DONE, 10, BASE));
        repository.appendEvent(event("CE2", "L002", CreditEvent.CreditEventType.LESSON_DONE, 5,
                BASE.plus(1, ChronoUnit.DAYS)));
        assertThat(ledger.replayScoreAt(777L, BASE.plus(2, ChronoUnit.DAYS))).isEqualTo(15);

        CreditSnapshot snapshot = ledger.generateSnapshot(777L, BASE.plus(2, ChronoUnit.DAYS));
        assertThat(snapshot.snapshotAt())
                .isEqualTo(Instant.parse("2026-07-01T00:00:00Z"));
        assertThat(snapshot.score()).isEqualTo(15);

        // 快照后：-3；回放 = 快照 15 + 其后事件 -3 = 12
        repository.appendEvent(event("CE3", "L003", CreditEvent.CreditEventType.NO_SHOW, -3,
                BASE.plus(20, ChronoUnit.DAYS)));
        assertThat(ledger.replayScoreAt(777L, BASE.plus(25, ChronoUnit.DAYS))).isEqualTo(12);

        CreditSnapshot latest = repository.findLatestSnapshot(777L, BASE.plus(25, ChronoUnit.DAYS)).orElseThrow();
        assertThat(latest.score()).isEqualTo(15);
        assertThat(latest.snapshotAt()).isEqualTo(Instant.parse("2026-07-01T00:00:00Z"));
    }

    @Test
    void snapshotUpsertIsIdempotentPerTeacherAndTime() {
        repository.appendEvent(event("CE1", "L001", CreditEvent.CreditEventType.LESSON_DONE, 10, BASE));
        CreditSnapshot first = repository.saveSnapshot(
                new CreditSnapshot(null, 777L, Instant.parse("2026-07-01T00:00:00Z"),
                        10, 10, 2, "T1"));
        CreditSnapshot second = repository.saveSnapshot(
                new CreditSnapshot(null, 777L, Instant.parse("2026-07-01T00:00:00Z"),
                        10, 20, 1, "T2"));

        assertThat(second.id()).isEqualTo(first.id());
        CreditSnapshot latest = repository.findLatestSnapshot(777L, BASE.plus(60, ChronoUnit.DAYS)).orElseThrow();
        assertThat(latest.exposureQuota()).isEqualTo(20);
        assertThat(latest.priorityLevel()).isEqualTo(1);
        assertThat(latest.feeTier()).isEqualTo("T2");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM credit_snapshot WHERE teacher_id = 777", Integer.class)).isEqualTo(1);
    }

    @Test
    void creditEventIsAppendOnly() {
        repository.appendEvent(event("CE1", "L001", CreditEvent.CreditEventType.LESSON_DONE, 10, BASE));

        assertThatThrownBy(() -> jdbcTemplate.update("UPDATE credit_event SET delta = 99"))
                .as("UPDATE credit_event 必须被触发器拒绝")
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM credit_event"))
                .as("DELETE credit_event 必须被触发器拒绝")
                .isInstanceOf(DataAccessException.class);
        assertThat(jdbcTemplate.queryForObject("SELECT delta FROM credit_event", Integer.class)).isEqualTo(10);
    }

    private static CreditEvent event(String eventNo, String sourceNo,
                                     CreditEvent.CreditEventType type, int delta, Instant at) {
        return new CreditEvent(null, eventNo, 777L, type, sourceNo, delta, at);
    }

    /** db/domain 迁移位于 platform-bootstrap 模块源码目录（reputation 不依赖 bootstrap）。 */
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
