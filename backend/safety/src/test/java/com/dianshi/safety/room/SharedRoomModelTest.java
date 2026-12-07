package com.dianshi.safety.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T077 验收（MySQL 8.0.36 + Flyway db/domain）：
 * <ul>
 *   <li>{@code shared_room} / {@code shared_room_booking} 迁移可应用；</li>
 *   <li>{@code uk_room_slot (room_id, start_at)} 冲突时插入失败。</li>
 * </ul>
 */
@Testcontainers
class SharedRoomModelTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void migrate() {
        DataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .locations("filesystem:" + domainMigrationsDir())
                .load()
                .migrate();
        jdbcTemplate = new JdbcTemplate(dataSource);
    }

    @BeforeEach
    void clean() {
        jdbcTemplate.update("DELETE FROM shared_room_booking");
        jdbcTemplate.update("DELETE FROM shared_room");
        jdbcTemplate.update("INSERT INTO shared_room (room_no, name, address, capacity) "
                + "VALUES ('R001', '一号教室', '海淀区中关村 1 号', 4)");
    }

    @Test
    @DisplayName("迁移后存在 shared_room / shared_room_booking 两表")
    void tablesExist() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT LOWER(TABLE_NAME) FROM INFORMATION_SCHEMA.TABLES "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN "
                        + "('shared_room', 'shared_room_booking')", String.class);
        assertThat(tables).containsExactlyInAnyOrder("shared_room", "shared_room_booking");
    }

    @Test
    @DisplayName("uk_room_slot (room_id, start_at) 冲突时插入失败")
    void duplicateRoomSlotRejected() {
        long roomId = jdbcTemplate.queryForObject("SELECT id FROM shared_room WHERE room_no = 'R001'", Long.class);

        jdbcTemplate.update("""
                INSERT INTO shared_room_booking (booking_no, room_id, lesson_no, start_at, end_at)
                VALUES ('B001', ?, 'L001', '2026-12-10 18:00:00', '2026-12-10 19:00:00')
                """, roomId);

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO shared_room_booking (booking_no, room_id, lesson_no, start_at, end_at)
                VALUES ('B002', ?, 'L002', '2026-12-10 18:00:00', '2026-12-10 19:30:00')
                """, roomId))
                .as("同教室同一开始时刻必须被 uk_room_slot 拒绝")
                .isInstanceOf(DuplicateKeyException.class);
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
