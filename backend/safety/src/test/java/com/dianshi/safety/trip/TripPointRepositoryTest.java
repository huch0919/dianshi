package com.dianshi.safety.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;

/**
 * T065 真库验收（MySQL 8.0.36 + Flyway db/domain，V24__trip_point）：
 * <ul>
 *   <li>追加写入返回自增主键，字段可原样回读；</li>
 *   <li>{@code findLatestByLesson} 取 recorded_at 最新、{@code listByLesson} 受 limit 约束；</li>
 *   <li>{@code uk_point_no} 冲突拒绝；BEFORE DELETE 触发器拒绝物理删除；</li>
 *   <li>保留期清理只清坐标，元数据保留；</li>
 *   <li>真仓储 + 用例层：±2h 边界、非本人 403。</li>
 * </ul>
 */
@Testcontainers
class TripPointRepositoryTest {

    private static final String LESSON_NO = "L002";
    private static final long TEACHER = 10L;
    private static final long GUARDIAN = 20L;
    private static final Instant START = Instant.parse("2026-12-10T10:00:00Z");
    private static final Instant END = Instant.parse("2026-12-10T12:00:00Z");
    private static final double LAT = 39.9042;
    private static final double LON = 116.4074;

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static JdbcTemplate jdbcTemplate;
    private static TripPointRepository repository;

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
        repository = new TripPointRepository(jdbcTemplate);
    }

    @BeforeEach
    void clean() {
        // 表上有 BEFORE DELETE 触发器，清理必须 TRUNCATE（不能用 DELETE）
        jdbcTemplate.update("TRUNCATE TABLE trip_point");
    }

    @Test
    @DisplayName("追加写入返回自增主键，且字段可原样回读")
    void insertPersistsAndReturnsGeneratedKey() {
        TripPoint point = new TripPoint(null, "TP-R001", LESSON_NO, TripPoint.TYPE_DEPART,
                LAT, LON, 12, TripPoint.SOURCE_DEVICE, START.plusSeconds(60), null);

        long id = repository.insert(point);

        assertThat(id).isPositive();
        TripPoint saved = repository.findLatestByLesson(LESSON_NO).orElseThrow();
        assertThat(saved.id()).isEqualTo(id);
        assertThat(saved.pointNo()).isEqualTo("TP-R001");
        assertThat(saved.lessonNo()).isEqualTo(LESSON_NO);
        assertThat(saved.pointType()).isEqualTo(TripPoint.TYPE_DEPART);
        assertThat(saved.latitude()).isEqualTo(LAT);
        assertThat(saved.longitude()).isEqualTo(LON);
        assertThat(saved.accuracyM()).isEqualTo(12);
        assertThat(saved.source()).isEqualTo(TripPoint.SOURCE_DEVICE);
        assertThat(saved.recordedAt()).isEqualTo(START.plusSeconds(60));
        assertThat(saved.createdAt()).isNotNull();
    }

    @Test
    @DisplayName("findLatestByLesson 按 recorded_at 取最新，无记录返回 empty")
    void findLatestOrdersByRecordedAt() {
        repository.insert(point("TP-OLD", START));
        repository.insert(point("TP-NEW", START.plusSeconds(600)));

        assertThat(repository.findLatestByLesson(LESSON_NO).orElseThrow().pointNo())
                .isEqualTo("TP-NEW");
        assertThat(repository.findLatestByLesson("L-NOT-EXIST")).isEmpty();
    }

    @Test
    @DisplayName("listByLesson 受 limit 约束并按 recorded_at 倒序返回最新记录")
    void listByLessonRespectsLimitAndOrder() {
        repository.insert(point("TP-1", START));
        repository.insert(point("TP-2", START.plusSeconds(60)));
        repository.insert(point("TP-3", START.plusSeconds(120)));

        List<TripPoint> latestTwo = repository.listByLesson(LESSON_NO, 2);

        assertThat(latestTwo).extracting(TripPoint::pointNo)
                .containsExactly("TP-3", "TP-2");
    }

    @Test
    @DisplayName("point_no 唯一约束冲突时插入失败")
    void duplicatePointNoRejected() {
        repository.insert(point("TP-DUP", START));

        assertThatThrownBy(() -> repository.insert(point("TP-DUP", START.plusSeconds(60))))
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    @DisplayName("BEFORE DELETE 触发器拒绝物理删除（append-only）")
    void physicalDeleteRejectedByTrigger() {
        repository.insert(point("TP-KEEP", START));

        assertThatThrownBy(() -> jdbcTemplate.update("DELETE FROM trip_point WHERE point_no = ?", "TP-KEEP"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
        assertThat(repository.listByLesson(LESSON_NO, 10)).hasSize(1);
    }

    @Test
    @DisplayName("保留期清理只清空坐标，point_type/lesson_no/recorded_at 保留")
    void purgeCoordinatesKeepsMetadata() {
        Instant cutoff = START.plusSeconds(30 * 60);
        repository.insert(point("TP-PURGE", START));
        repository.insert(new TripPoint(null, "TP-FRESH", LESSON_NO, TripPoint.TYPE_ARRIVE,
                40.0, 116.5, 8, TripPoint.SOURCE_DEVICE, START.plusSeconds(3600), null));

        int updated = repository.purgeCoordinatesBefore(cutoff);

        assertThat(updated).isEqualTo(1);
        TripPoint purged = findByPointNo("TP-PURGE");
        assertThat(purged.latitude()).isNull();
        assertThat(purged.longitude()).isNull();
        assertThat(purged.pointType()).isEqualTo(TripPoint.TYPE_DEPART);
        assertThat(purged.lessonNo()).isEqualTo(LESSON_NO);
        assertThat(purged.recordedAt()).isEqualTo(START);
        TripPoint fresh = findByPointNo("TP-FRESH");
        assertThat(fresh.latitude()).isEqualTo(40.0);
        assertThat(fresh.longitude()).isEqualTo(116.5);
    }

    @Test
    @DisplayName("真仓储 + 用例层：±2h 边界恰好通过，越界 1 秒被拒（400）")
    void recordWindowBoundaryWithRealRepository() {
        TripPointService service = service();

        assertThat(service.record(LESSON_NO, TEACHER,
                command(TripPoint.TYPE_DEPART, START.minus(TripPointService.RECORD_WINDOW))).id())
                .isPositive();
        assertThat(service.record(LESSON_NO, TEACHER,
                command(TripPoint.TYPE_ARRIVE, END.plus(TripPointService.RECORD_WINDOW))).id())
                .isPositive();

        assertThatThrownBy(() -> service.record(LESSON_NO, TEACHER,
                command(TripPoint.TYPE_MANUAL,
                        START.minus(TripPointService.RECORD_WINDOW).minusSeconds(1))))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        assertThatThrownBy(() -> service.record(LESSON_NO, TEACHER,
                command(TripPoint.TYPE_MANUAL,
                        END.plus(TripPointService.RECORD_WINDOW).plusSeconds(1))))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));

        assertThat(countRows()).isEqualTo(2);
    }

    @Test
    @DisplayName("真仓储 + 用例层：非本人课次上报 403 且不落库")
    void recordRejectsOtherTeacherWithRealRepository() {
        TripPointService service = service();

        assertThatThrownBy(() -> service.record(LESSON_NO, 999L,
                command(TripPoint.TYPE_DEPART, START.plusSeconds(60))))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(countRows()).isZero();
    }

    private static TripPoint point(String pointNo, Instant recordedAt) {
        return new TripPoint(null, pointNo, LESSON_NO, TripPoint.TYPE_DEPART,
                LAT, LON, 10, TripPoint.SOURCE_DEVICE, recordedAt, null);
    }

    private static TripPointService.PointCommand command(String type, Instant recordedAt) {
        return new TripPointService.PointCommand(type, LAT, LON, 10,
                TripPoint.SOURCE_DEVICE, recordedAt);
    }

    private static TripPointService service() {
        LessonAccessPort accessPort = lessonNo -> LESSON_NO.equals(lessonNo)
                ? Optional.of(new LessonAccessPort.LessonAccess(TEACHER, GUARDIAN, START, END))
                : Optional.empty();
        return new TripPointService(repository, accessPort, lessonNo -> true);
    }

    private static TripPoint findByPointNo(String pointNo) {
        return repository.listByLesson(LESSON_NO, 10).stream()
                .filter(point -> pointNo.equals(point.pointNo()))
                .findFirst()
                .orElseThrow();
    }

    private static int countRows() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM trip_point", Integer.class);
        return count == null ? 0 : count;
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
