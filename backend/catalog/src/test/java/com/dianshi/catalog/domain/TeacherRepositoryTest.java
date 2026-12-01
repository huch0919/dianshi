package com.dianshi.catalog.domain;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T019：teacher / application_record 迁移与仓储验收。
 * Testcontainers MySQL 8.0.36 上执行 Flyway db/domain 迁移（V1–V4 全部应用成功即验证迁移合法），
 * 再验证仓储的回读、默认值、乐观锁与唯一约束行为。
 */
@Testcontainers
class TeacherRepositoryTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            // Testcontainers 的 MySQL 默认开启 binlog；V2 的 append-only 触发器需要放开该限制
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static final Instant VERIFY_AT = Instant.parse("2026-11-20T10:00:00Z");
    private static final LocalDate CERT_EXPIRE_AT = LocalDate.of(2027, 6, 30);
    private static final double BASE_LAT = 31.2304;
    private static final double BASE_LON = 121.4737;
    private static final List<Map<String, Object>> AVAILABILITY =
            List.of(Map.of("day", 1, "slots", List.of("09:00-11:00")));

    private static JdbcTemplate jdbcTemplate;
    private static TeacherRepository repository;

    @BeforeAll
    static void migrateAndWireRepository() {
        DataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .locations("filesystem:" + domainMigrationsDir())
                .load()
                .migrate();
        jdbcTemplate = new JdbcTemplate(dataSource);
        repository = new TeacherRepository(jdbcTemplate, new ObjectMapper());
    }

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM teacher");
        jdbcTemplate.update("DELETE FROM application_record");
    }

    @Test
    void flywayAppliesDomainMigrationsV1ToV4() {
        List<Map<String, Object>> history = jdbcTemplate.queryForList(
                "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank");
        // V1–V4 为本任务范围；V5+（如 account）由其他任务陆续追加，须全部成功
        assertThat(history.size()).isGreaterThanOrEqualTo(4);
        assertThat(history.stream().map(row -> String.valueOf(row.get("version"))).limit(4))
                .containsExactly("1", "2", "3", "4");
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isEqualTo(Boolean.TRUE));
    }

    @Test
    void insertThenReadBackRoundTripsEveryField() {
        repository.insert(approvedTeacher());

        Teacher loaded = repository.findByTeacherNo("T202611270001").orElseThrow();
        assertThat(loaded.teacherNo()).isEqualTo("T202611270001");
        assertThat(loaded.accountId()).isEqualTo(1001L);
        assertThat(loaded.displayName()).isEqualTo("编程猫老师");
        assertThat(loaded.realNameRef()).isEqualTo("PERSON-REF-001");
        assertThat(loaded.subjectCodes()).containsExactly("MATH_K12", "PHYSICS_K12");
        assertThat(loaded.gradeBand()).isEqualTo("JUNIOR");
        assertThat(loaded.styleTags()).containsExactly("耐心", "启发式");
        assertThat(loaded.teachYears()).isEqualTo(5);
        assertThat(loaded.verifyStatus()).isEqualTo(Teacher.VerifyStatus.APPROVED);
        assertThat(loaded.verifyAt()).isEqualTo(VERIFY_AT);
        assertThat(loaded.certExpireAt()).isEqualTo(CERT_EXPIRE_AT);
        assertThat(loaded.pricePerLesson()).isEqualTo(15000L);
        assertThat(loaded.onlineEnabled()).isTrue();
        assertThat(loaded.radiusM()).isEqualTo(5000);
        assertThat(loaded.baseLat()).isEqualTo(BASE_LAT);
        assertThat(loaded.baseLon()).isEqualTo(BASE_LON);
        assertThat(loaded.creditScore()).isEqualTo(720);
        assertThat(loaded.feeTier()).isEqualTo("T2");
        assertThat(loaded.availability()).isEqualTo(AVAILABILITY);
        assertThat(loaded.status()).isEqualTo("ACTIVE");
        assertThat(loaded.version()).isZero();

        assertThat(repository.findByAccountId(1001L).orElseThrow().teacherNo()).isEqualTo("T202611270001");
        assertThat(repository.findByTeacherNo("T-NOT-EXIST")).isEmpty();
    }

    @Test
    void minimalInsertAppliesDatabaseDefaults() {
        repository.insert(minimalTeacher("T202611270002", 1002L));

        Teacher loaded = repository.findByTeacherNo("T202611270002").orElseThrow();
        assertThat(loaded.verifyStatus()).isEqualTo(Teacher.VerifyStatus.PENDING);
        assertThat(loaded.creditScore()).isEqualTo(600);
        assertThat(loaded.feeTier()).isEqualTo("T1");
        assertThat(loaded.status()).isEqualTo("ACTIVE");
        assertThat(loaded.onlineEnabled()).isFalse();
        assertThat(loaded.subjectCodes()).isEmpty();
        assertThat(loaded.styleTags()).isEmpty();
        assertThat(loaded.availability()).isEmpty();
        assertThat(loaded.version()).isZero();
    }

    @Test
    void updateProfileBumpsVersionAndRespectsOptimisticLock() {
        repository.insert(approvedTeacher());

        int rows = repository.updateProfile("T202611270001",
                List.of("严谨"), List.of(Map.of("day", 2, "slots", List.of("14:00-16:00"))),
                20000L, false, 8000, 39.9042, 116.4074, 0);
        assertThat(rows).isEqualTo(1);

        Teacher updated = repository.findByTeacherNo("T202611270001").orElseThrow();
        assertThat(updated.styleTags()).containsExactly("严谨");
        assertThat(updated.availability())
                .isEqualTo(List.of(Map.of("day", 2, "slots", List.of("14:00-16:00"))));
        assertThat(updated.pricePerLesson()).isEqualTo(20000L);
        assertThat(updated.onlineEnabled()).isFalse();
        assertThat(updated.radiusM()).isEqualTo(8000);
        assertThat(updated.baseLat()).isEqualTo(39.9042);
        assertThat(updated.baseLon()).isEqualTo(116.4074);
        assertThat(updated.version()).isEqualTo(1);

        assertThat(repository.updateProfile("T202611270001", List.of(), List.of(),
                1L, true, null, null, null, 0))
                .as("过期 version 不得更新")
                .isZero();
        Teacher unchanged = repository.findByTeacherNo("T202611270001").orElseThrow();
        assertThat(unchanged.version()).isEqualTo(1);
        assertThat(unchanged.pricePerLesson()).isEqualTo(20000L);

        assertThat(repository.updateProfile("T202611270001", List.of("严谨"), List.of(),
                20000L, false, null, null, null, 1))
                .as("空基准点应清空 base_location")
                .isEqualTo(1);
        Teacher cleared = repository.findByTeacherNo("T202611270001").orElseThrow();
        assertThat(cleared.baseLat()).isNull();
        assertThat(cleared.baseLon()).isNull();
        assertThat(cleared.radiusM()).isNull();
        assertThat(cleared.version()).isEqualTo(2);
    }

    @Test
    void updateVerifyStatusAdvancesOnlyFromMatchingStatus() {
        repository.insert(minimalTeacher("T202611270003", 1003L));
        Instant verifyAt = Instant.parse("2026-11-27T08:30:00Z");
        LocalDate certExpireAt = LocalDate.of(2027, 11, 27);

        assertThat(repository.updateVerifyStatus("T202611270003",
                Teacher.VerifyStatus.PENDING, Teacher.VerifyStatus.APPROVED, verifyAt, certExpireAt))
                .isEqualTo(1);
        Teacher approved = repository.findByTeacherNo("T202611270003").orElseThrow();
        assertThat(approved.verifyStatus()).isEqualTo(Teacher.VerifyStatus.APPROVED);
        assertThat(approved.verifyAt()).isEqualTo(verifyAt);
        assertThat(approved.certExpireAt()).isEqualTo(certExpireAt);

        assertThat(repository.updateVerifyStatus("T202611270003",
                Teacher.VerifyStatus.APPROVED, Teacher.VerifyStatus.EXPIRED, null, null))
                .isEqualTo(1);
        assertThat(repository.findByTeacherNo("T202611270003").orElseThrow().verifyStatus())
                .isEqualTo(Teacher.VerifyStatus.EXPIRED);

        assertThat(repository.updateVerifyStatus("T202611270003",
                Teacher.VerifyStatus.APPROVED, Teacher.VerifyStatus.EXPIRED, null, null))
                .as("状态已推进，from 条件不再命中")
                .isZero();
        assertThat(repository.updateVerifyStatus("T-UNKNOWN",
                Teacher.VerifyStatus.PENDING, Teacher.VerifyStatus.APPROVED, verifyAt, certExpireAt))
                .isZero();
    }

    @Test
    void listExpiredBeforeReturnsOnlyApprovedWithPastCertExpire() {
        LocalDate today = LocalDate.now();
        repository.insert(approvedTeacherWithExpire("T202611270004", 1004L, today.minusDays(1)));
        repository.insert(approvedTeacherWithExpire("T202611270005", 1005L, today));
        repository.insert(approvedTeacherWithExpire("T202611270006", 1006L, today.plusDays(30)));
        repository.insert(new Teacher("T202611270007", 1007L, "待审老师", "PERSON-REF-1007",
                null, "SENIOR", null, 2, null, null, today.minusDays(1),
                9000L, null, null, null, null, null, null, null, null, 0));

        List<Teacher> expired = repository.listExpiredBefore(today);
        assertThat(expired).extracting(Teacher::teacherNo).containsExactly("T202611270004");
    }

    @Test
    void applicationRecordInsertFindAndUpdateRoundTrips() {
        Instant submittedAt = Instant.parse("2026-11-27T08:00:00Z");
        List<Map<String, Object>> certificates = List.of(
                Map.of("type", "TEACHER_CERT", "level", "SENIOR"),
                Map.of("type", "DEGREE_CERT", "school", "华东师范大学"));
        repository.insertApplication(new ApplicationRecord("AP202611270001", 2001L, null,
                "本科/计算机科学与技术", 3, certificates, "PERSON-REF-2001",
                null, null, submittedAt, null, null));

        ApplicationRecord loaded = repository.findApplicationByNo("AP202611270001").orElseThrow();
        assertThat(loaded.applicationNo()).isEqualTo("AP202611270001");
        assertThat(loaded.accountId()).isEqualTo(2001L);
        assertThat(loaded.teacherNo()).isNull();
        assertThat(loaded.education()).isEqualTo("本科/计算机科学与技术");
        assertThat(loaded.teachYears()).isEqualTo(3);
        assertThat(loaded.certificates()).isEqualTo(certificates);
        assertThat(loaded.realNameRef()).isEqualTo("PERSON-REF-2001");
        assertThat(loaded.status()).isEqualTo("PENDING");
        assertThat(loaded.rejectReasons()).isNull();
        assertThat(loaded.submittedAt()).isEqualTo(submittedAt);
        assertThat(loaded.reviewedAt()).isNull();
        assertThat(loaded.reviewedBy()).isNull();

        Instant reviewedAt = Instant.parse("2026-11-28T09:30:00Z");
        List<String> reasons = List.of("资质材料不清晰", "教龄证明缺失");
        assertThat(repository.updateApplicationStatus("AP202611270001", "REJECTED", reasons, reviewedAt, 999L))
                .isEqualTo(1);
        ApplicationRecord rejected = repository.findApplicationByNo("AP202611270001").orElseThrow();
        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.rejectReasons()).containsExactlyElementsOf(reasons);
        assertThat(rejected.reviewedAt()).isEqualTo(reviewedAt);
        assertThat(rejected.reviewedBy()).isEqualTo(999L);

        repository.insertApplication(new ApplicationRecord("AP202611270002", 2001L, null,
                null, null, null, null, null, null, submittedAt.plusSeconds(3600), null, null));
        assertThat(repository.findLatestApplicationByAccountId(2001L).orElseThrow().applicationNo())
                .isEqualTo("AP202611270002");
        assertThat(repository.findApplicationByNo("AP-NOT-EXIST")).isEmpty();
    }

    @Test
    void duplicateAccountOrTeacherNoInsertIsRejectedByDatabase() {
        repository.insert(minimalTeacher("T202611270008", 3001L));
        assertThatThrownBy(() -> repository.insert(minimalTeacher("T202611270009", 3001L)))
                .as("uk_account 必须拒绝同一账户重复建档")
                .isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> repository.insert(minimalTeacher("T202611270008", 3002L)))
                .as("uk_teacher_no 必须拒绝重复业务编号")
                .isInstanceOf(DuplicateKeyException.class);
    }

    // ---------------------------------------------------------------- fixtures

    private static Teacher approvedTeacher() {
        return new Teacher("T202611270001", 1001L, "编程猫老师", "PERSON-REF-001",
                List.of("MATH_K12", "PHYSICS_K12"), "JUNIOR", List.of("耐心", "启发式"), 5,
                Teacher.VerifyStatus.APPROVED, VERIFY_AT, CERT_EXPIRE_AT, 15000L, true, 5000,
                BASE_LAT, BASE_LON, 720, "T2", AVAILABILITY, "ACTIVE", 0);
    }

    private static Teacher approvedTeacherWithExpire(String teacherNo, long accountId, LocalDate certExpireAt) {
        return new Teacher(teacherNo, accountId, "到期老师" + accountId, "PERSON-REF-" + accountId,
                List.of("MATH_K12"), "JUNIOR", List.of("严谨"), 8, Teacher.VerifyStatus.APPROVED,
                Instant.parse("2026-01-10T00:00:00Z"), certExpireAt, 18000L, true, 3000,
                null, null, 680, "T1", List.of(), "ACTIVE", 0);
    }

    private static Teacher minimalTeacher(String teacherNo, long accountId) {
        return new Teacher(teacherNo, accountId, "最小档案" + accountId, "PERSON-REF-" + accountId,
                null, "PRIMARY", null, 1, null, null, null,
                8000L, null, null, null, null, null, null, null, null, 0);
    }

    /**
     * db/domain 迁移位于 platform-bootstrap 模块源码目录（catalog 不依赖 bootstrap，
     * 无法走 classpath），以相对工作目录定位；surefire 工作目录为 catalog 模块根。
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
