package com.dianshi.booking.domain;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.sql.DataSource;

import com.dianshi.booking.statemachine.LessonStates;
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
 * T053/T056/T057/T059：lesson 迁移与仓储验收。Testcontainers MySQL 8.0.36 上执行
 * Flyway db/domain 全量迁移（V1–V10 全部应用成功即验证 V10__lesson.sql 合法），
 * 再验证回读、乐观推进守卫、markFinished/markConfirmed/markSettledTry、
 * idx_status_deadline 超时扫描与消课统计。
 */
@Testcontainers
class LessonRepositoryTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            // Testcontainers 的 MySQL 默认开启 binlog；V2 的 append-only 触发器需要放开该限制
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static final Instant START = Instant.parse("2026-12-09T18:00:00Z");
    private static final Instant END = Instant.parse("2026-12-09T19:00:00Z");
    private static final Instant DEADLINE = END.plus(48, ChronoUnit.HOURS);
    private static final Instant FINISHED_AT = Instant.parse("2026-12-09T19:05:00Z");

    private static JdbcTemplate jdbcTemplate;
    private static LessonRepository lessonRepository;

    @BeforeAll
    static void migrateAndWireRepositories() {
        DataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .locations("filesystem:" + domainMigrationsDir())
                .load()
                .migrate();
        jdbcTemplate = new JdbcTemplate(dataSource);
        lessonRepository = new LessonRepository(jdbcTemplate);
    }

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM lesson");
        jdbcTemplate.update("DELETE FROM `order`");
    }

    @Test
    void flywayAppliesAllDomainMigrationsUpToV10() {
        List<Map<String, Object>> history = jdbcTemplate.queryForList(
                "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank");
        // 全量 V1~V10 必须全部应用成功（V10__lesson.sql 即本次新增迁移）
        assertThat(history.stream().map(row -> String.valueOf(row.get("version"))))
                .containsSubsequence("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isEqualTo(Boolean.TRUE));
    }

    @Test
    void lessonInsertThenReadBackRoundTripsEveryField() {
        lessonRepository.insert(lesson("L1", 1, LessonStates.SCHEDULED, DEADLINE));

        Lesson loaded = lessonRepository.findByLessonNo("L1").orElseThrow();
        assertThat(loaded.id()).isNotNull();
        assertThat(loaded.lessonNo()).isEqualTo("L1");
        assertThat(loaded.orderNo()).isEqualTo("O1");
        assertThat(loaded.seqNo()).isEqualTo(1);
        assertThat(loaded.teacherId()).isEqualTo(201L);
        assertThat(loaded.studentId()).isEqualTo(101L);
        assertThat(loaded.roomId()).as("未分配教室时 room_id 为空").isNull();
        assertThat(loaded.scheduledStart()).isEqualTo(START);
        assertThat(loaded.scheduledEnd()).isEqualTo(END);
        assertThat(loaded.mode()).isEqualTo("ONLINE");
        assertThat(loaded.teacherCheckinAt()).as("打卡前 teacher_checkin_at 为空").isNull();
        assertThat(loaded.confirmDeadline()).isEqualTo(DEADLINE);
        assertThat(loaded.confirmedAt()).as("确认前 confirmed_at 为空").isNull();
        assertThat(loaded.status()).isEqualTo(LessonStates.SCHEDULED);
        assertThat(loaded.noShowParty()).as("未判爽约时三列均为空").isNull();
        assertThat(loaded.noShowAt()).isNull();
        assertThat(loaded.refundRatioBps()).isNull();
        assertThat(loaded.createdAt()).isNotNull();
        assertThat(lessonRepository.findByLessonNo("L-NOT-EXIST")).isEmpty();
    }

    @Test
    void listByOrderNoReturnsSeqAscending() {
        lessonRepository.insert(lesson("L2", 2, LessonStates.SCHEDULED, DEADLINE));
        lessonRepository.insert(lesson("L1", 1, LessonStates.SCHEDULED, DEADLINE));

        assertThat(lessonRepository.listByOrderNo("O1")).extracting(Lesson::seqNo)
                .containsExactly(1, 2);
        assertThat(lessonRepository.listByOrderNo("O-NOT-EXIST")).isEmpty();
    }

    @Test
    void listByTeacherFiltersTimeWindowUsingIdxTeacherTime() {
        lessonRepository.insert(lesson("L1", 1, LessonStates.SCHEDULED, DEADLINE));
        lessonRepository.insert(shifted("L2", 2, START.plusSeconds(7 * 24 * 3600)));
        lessonRepository.insert(shifted("L3", 3, START.plusSeconds(14 * 24 * 3600)));
        lessonRepository.insert(otherTeacher("L9"));

        Instant week2 = START.plusSeconds(6 * 24 * 3600);
        // 上界取第 10 天（[week2, week3) 仅覆盖第 7 天的 L2；第 14 天的 L3 不在窗口内）
        Instant week3 = START.plusSeconds(10 * 24 * 3600);
        assertThat(lessonRepository.listByTeacher(201L, week2, week3))
                .extracting(Lesson::lessonNo).containsExactly("L2");
        assertThat(lessonRepository.listByTeacher(201L, null, null))
                .extracting(Lesson::lessonNo).containsExactly("L1", "L2", "L3");
        // 999 号教师仅一节课（otherTeacher 的 L9）；未知教师返回空
        assertThat(lessonRepository.listByTeacher(999L, null, null))
                .extracting(Lesson::lessonNo).containsExactly("L9");
        assertThat(lessonRepository.listByTeacher(12345L, null, null)).isEmpty();
    }

    @Test
    void updateStatusAdvancesOnlyFromMatchingStatus() {
        lessonRepository.insert(lesson("L1", 1, LessonStates.SCHEDULED, DEADLINE));

        assertThat(lessonRepository.updateStatus("L1", LessonStates.SCHEDULED, LessonStates.STARTED)).isEqualTo(1);
        assertThat(lessonRepository.updateStatus("L1", LessonStates.SCHEDULED, LessonStates.STARTED))
                .as("from 条件不再命中，乐观推进返回 0").isZero();
        assertThat(lessonRepository.findByLessonNo("L1").orElseThrow().status()).isEqualTo(LessonStates.STARTED);
        assertThat(lessonRepository.updateStatus("L-UNKNOWN", LessonStates.SCHEDULED, LessonStates.STARTED))
                .isZero();
    }

    @Test
    void markFinishedAdvancesFinishedToPendingConfirmWithDeadline() {
        lessonRepository.insert(lesson("L1", 1, LessonStates.SCHEDULED, DEADLINE));
        lessonRepository.updateStatus("L1", LessonStates.SCHEDULED, LessonStates.FINISHED);

        assertThat(lessonRepository.markFinished("L1", FINISHED_AT, FINISHED_AT.plus(48, ChronoUnit.HOURS)))
                .isEqualTo(1);
        Lesson pending = lessonRepository.findByLessonNo("L1").orElseThrow();
        assertThat(pending.status()).isEqualTo(LessonStates.PENDING_CONFIRM);
        assertThat(pending.confirmDeadline()).isEqualTo(FINISHED_AT.plus(48, ChronoUnit.HOURS));

        // 已不在 FINISHED：再次 markFinished 不命中（0 行），状态与截止时间不再变化
        assertThat(lessonRepository.markFinished("L1", FINISHED_AT, FINISHED_AT.plus(48, ChronoUnit.HOURS)))
                .isZero();
        assertThat(lessonRepository.findByLessonNo("L1").orElseThrow().confirmDeadline())
                .isEqualTo(FINISHED_AT.plus(48, ChronoUnit.HOURS));
    }

    @Test
    void markConfirmedWritesConfirmedAtAndIsConditional() {
        lessonRepository.insert(lesson("L1", 1, LessonStates.SCHEDULED, DEADLINE));
        lessonRepository.updateStatus("L1", LessonStates.SCHEDULED, LessonStates.FINISHED);
        lessonRepository.markFinished("L1", FINISHED_AT, FINISHED_AT.plus(48, ChronoUnit.HOURS));

        Instant confirmedAt = Instant.parse("2026-12-10T02:00:00Z");
        assertThat(lessonRepository.markConfirmed("L1", confirmedAt)).isEqualTo(1);
        Lesson confirmed = lessonRepository.findByLessonNo("L1").orElseThrow();
        assertThat(confirmed.status()).isEqualTo(LessonStates.CONFIRMED);
        assertThat(confirmed.confirmedAt()).isEqualTo(confirmedAt);

        assertThat(lessonRepository.markConfirmed("L1", confirmedAt))
                .as("PENDING_CONFIRM 已消费，重复确认返回 0").isZero();
        assertThat(lessonRepository.markConfirmed("L-UNKNOWN", confirmedAt)).isZero();
    }

    @Test
    void markSettledTryOnlyAdvancesConfirmedLessons() {
        lessonRepository.insert(lesson("L1", 1, LessonStates.SCHEDULED, DEADLINE));
        assertThat(lessonRepository.markSettledTry("L1"))
                .as("SCHEDULED 课次不可被结算事件推进（乱序防御）").isZero();

        lessonRepository.updateStatus("L1", LessonStates.SCHEDULED, LessonStates.FINISHED);
        lessonRepository.markFinished("L1", FINISHED_AT, FINISHED_AT.plus(48, ChronoUnit.HOURS));
        lessonRepository.markConfirmed("L1", Instant.now());
        assertThat(lessonRepository.markSettledTry("L1")).isEqualTo(1);
        assertThat(lessonRepository.findByLessonNo("L1").orElseThrow().status()).isEqualTo(LessonStates.SETTLED);
        assertThat(lessonRepository.markSettledTry("L1"))
                .as("重复结算事件条件推进返回 0（幂等）").isZero();
    }

    @Test
    void listByStatusDeadlineBeforeReturnsOnlyOverduePendingConfirm() {
        lessonRepository.insert(lesson("L-OVERDUE", 1,
                LessonStates.PENDING_CONFIRM, Instant.parse("2026-12-01T00:00:00Z")));
        lessonRepository.insert(lesson("L-IN-TIME", 2,
                LessonStates.PENDING_CONFIRM, Instant.parse("2026-12-31T00:00:00Z")));
        lessonRepository.insert(lesson("L-CONFIRMED", 3,
                LessonStates.CONFIRMED, Instant.parse("2026-11-01T00:00:00Z")));

        List<Lesson> overdue = lessonRepository.listByStatusDeadlineBefore(
                LessonStates.PENDING_CONFIRM, Instant.parse("2026-12-10T00:00:00Z"));
        assertThat(overdue).extracting(Lesson::lessonNo)
                .as("idx_status_deadline 扫描：仅 PENDING_CONFIRM 且 deadline 已过的课次")
                .containsExactly("L-OVERDUE");
    }

    @Test
    void countByOrderStatusCountsGivenStatusesOnly() {
        lessonRepository.insert(lesson("L1", 1, LessonStates.SCHEDULED, DEADLINE));
        lessonRepository.insert(lesson("L2", 2, LessonStates.CONFIRMED, DEADLINE));
        lessonRepository.insert(lesson("L3", 3, LessonStates.SETTLED, DEADLINE));
        lessonRepository.insert(lesson("L4", 4, LessonStates.PENDING_ARBITRATION, DEADLINE));

        assertThat(lessonRepository.countByOrderStatus("O1",
                Set.of(LessonStates.CONFIRMED, LessonStates.SETTLED))).isEqualTo(2);
        assertThat(lessonRepository.countByOrderStatus("O1",
                Set.of(LessonStates.PENDING_ARBITRATION))).isEqualTo(1);
        assertThat(lessonRepository.countByOrderStatus("O1", Set.of())).isZero();
        assertThat(lessonRepository.countByOrderStatus("O-NOT-EXIST",
                Set.of(LessonStates.CONFIRMED))).isZero();
    }

    // ---------------------------------------------------------------- fixtures

    private static Lesson lesson(String lessonNo, int seqNo, LessonStates status, Instant confirmDeadline) {
        return new Lesson(null, lessonNo, "O1", seqNo, 201L, 101L, null,
                START, END, "ONLINE", null, confirmDeadline, null, status, null, null, null, null);
    }

    private static Lesson shifted(String lessonNo, int seqNo, Instant start) {
        return new Lesson(null, lessonNo, "O1", seqNo, 201L, 101L, null,
                start, start.plusSeconds(3600), "ONLINE", null,
                start.plusSeconds(3600).plus(48, ChronoUnit.HOURS), null,
                LessonStates.SCHEDULED, null, null, null, null);
    }

    private static Lesson otherTeacher(String lessonNo) {
        return new Lesson(null, lessonNo, "O2", 1, 999L, 101L, null,
                START, END, "ONLINE", null, DEADLINE, null,
                LessonStates.SCHEDULED, null, null, null, null);
    }

    /**
     * db/domain 迁移位于 platform-bootstrap 模块源码目录（booking 不依赖 bootstrap，
     * 无法走 classpath），以相对工作目录定位；surefire 工作目录为 booking 模块根。
     */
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
