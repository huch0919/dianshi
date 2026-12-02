package com.dianshi.demand;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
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
 * T030/T031：student_profile / demand_profile 迁移与仓储验收。
 * Testcontainers MySQL 8.0.36 上执行 Flyway db/domain 迁移（V1–V7 全部应用成功即验证迁移合法），
 * 再验证 minor_flag 派生、consent_ref 约束、版本化（旧版本 active=0）与 uk_student_version 冲突。
 */
@Testcontainers
class StudentDemandRepositoryTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            // Testcontainers 的 MySQL 默认开启 binlog；V2 的 append-only 触发器需要放开该限制
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static JdbcTemplate jdbcTemplate;
    private static StudentProfileRepository studentRepository;
    private static DemandProfileRepository demandRepository;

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
        studentRepository = new StudentProfileRepository(jdbcTemplate);
        demandRepository = new DemandProfileRepository(jdbcTemplate, new ObjectMapper());
    }

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM demand_profile");
        jdbcTemplate.update("DELETE FROM student_profile");
    }

    @Test
    void flywayAppliesDomainMigrationsThroughV7() {
        List<Map<String, Object>> history = jdbcTemplate.queryForList(
                "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank");
        assertThat(history.size()).isGreaterThanOrEqualTo(7);
        assertThat(history.stream().map(row -> String.valueOf(row.get("version"))))
                .as("V1–V7 必须全部在迁移历史中")
                .contains("1", "2", "3", "4", "5", "6", "7");
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isEqualTo(Boolean.TRUE));
    }

    @Test
    void studentInsertDerivesMinorFlagByGradeBand() {
        long minorId = studentRepository.insert(minorStudent("ST202612010001", 9001L, "GC20261201090000000001"));
        long adultId = studentRepository.insert(adultStudent("ST202612010002", 9002L));

        StudentProfile minor = studentRepository.findById(minorId).orElseThrow();
        assertThat(minor.studentNo()).isEqualTo("ST202612010001");
        assertThat(minor.guardianAccountId()).isEqualTo(9001L);
        assertThat(minor.personRef()).isEqualTo("PS-ST202612010001");
        assertThat(minor.nickname()).isEqualTo("学生小明");
        assertThat(minor.gradeBand()).isEqualTo("PRIMARY");
        assertThat(minor.gradeYear()).isEqualTo("G1");
        assertThat(minor.minorFlag()).as("PRIMARY 派生 minor_flag=1").isTrue();
        assertThat(minor.consentRef()).isEqualTo("GC20261201090000000001");
        assertThat(minor.status()).isEqualTo("ACTIVE");
        assertThat(minor.createdAt()).isNotNull();

        StudentProfile adult = studentRepository.findById(adultId).orElseThrow();
        assertThat(adult.minorFlag()).as("ADULT 派生 minor_flag=0").isFalse();
        assertThat(adult.consentRef()).as("成年人 consent_ref 可空").isNull();
        assertThat(adult.gradeYear()).isNull();

        assertThat(studentRepository.findByStudentNo("ST202612010002").orElseThrow().id()).isEqualTo(adultId);
        assertThat(studentRepository.findByStudentNo("ST-MISSING")).isEmpty();
    }

    @Test
    void minorWithoutConsentRefIsRejectedAtRepositoryLevel() {
        assertThatThrownBy(() -> studentRepository.insert(new StudentProfile(null, "ST202612010003",
                9003L, "PS-ST202612010003", "学生0003", "PRIMARY", null, true, null, "ACTIVE", null)))
                .as("无 consent_ref 的未成年档案必须被拒")
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.MINOR_CONSENT_REQUIRED));
        assertThatThrownBy(() -> studentRepository.insert(new StudentProfile(null, "ST202612010004",
                9004L, "PS-ST202612010004", "学生0004", "JUNIOR", null, true, " ", "ACTIVE", null)))
                .as("consent_ref 为空白同样被拒")
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.MINOR_CONSENT_REQUIRED));
        // 成年人不要求 consent_ref
        assertThat(studentRepository.insert(new StudentProfile(null, "ST202612010005",
                9005L, "PS-ST202612010005", "学生0005", "SENIOR", null, false, null, "ACTIVE", null)))
                .isPositive();
    }

    @Test
    void demandThreeUpdatesProduceFourRowsWithSingleActive() {
        long studentId = studentRepository.insert(adultStudent("ST202612010006", 9006L));
        String demandNo = "D202612010900000000001";

        demandRepository.insertNewVersion(demand(studentId, demandNo, 1, null));
        demandRepository.insertNewVersion(demand(studentId, demandNo, 2, null));
        demandRepository.deactivateOlder(studentId, 2);
        demandRepository.insertNewVersion(demand(studentId, demandNo, 3, null));
        demandRepository.deactivateOlder(studentId, 3);
        demandRepository.insertNewVersion(demand(studentId, demandNo, 4, null));
        demandRepository.deactivateOlder(studentId, 4);

        assertThat(demandRepository.countByStudentId(studentId)).as("三次更新后共四行").isEqualTo(4);
        List<Integer> versions = jdbcTemplate.queryForList(
                "SELECT version FROM demand_profile WHERE student_id = ? ORDER BY version",
                Integer.class, studentId);
        assertThat(versions).containsExactly(1, 2, 3, 4);

        Integer activeRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM demand_profile WHERE student_id = ? AND active = 1",
                Integer.class, studentId);
        assertThat(activeRows).as("active=1 仅一行").isEqualTo(1);

        DemandProfile active = demandRepository.findActiveByStudentId(studentId).orElseThrow();
        assertThat(active.version()).isEqualTo(4);
        assertThat(active.active()).isTrue();
        assertThat(demandRepository.findByDemandNoLatest(demandNo).orElseThrow().version()).isEqualTo(4);
        assertThat(demandRepository.findActiveByStudentId(-1L)).isEmpty();
        assertThat(demandRepository.findByDemandNoLatest("D-MISSING")).isEmpty();
    }

    @Test
    void demandRoundTripsAllFields() {
        long studentId = studentRepository.insert(adultStudent("ST202612010007", 9007L));
        List<Map<String, Object>> timeSlots =
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00"));
        DemandProfile demand = new DemandProfile(null, "D202612010900000000002", studentId, 1,
                List.of("MATH_K12", "PHYSICS_K12"), List.of("内向", "专注"),
                "巩固数学基础，冲刺期末", 10000L, 20000L, timeSlots, "OFFLINE",
                "LOC-ABCDEF0123456789ABCD", true, "ACTIVE", null);
        long demandId = demandRepository.insertNewVersion(demand);
        assertThat(demandId).isPositive();

        DemandProfile loaded = demandRepository.findByDemandNoLatest("D202612010900000000002").orElseThrow();
        assertThat(loaded.id()).isEqualTo(demandId);
        assertThat(loaded.demandNo()).isEqualTo("D202612010900000000002");
        assertThat(loaded.studentId()).isEqualTo(studentId);
        assertThat(loaded.version()).isEqualTo(1);
        assertThat(loaded.weakSubjects()).containsExactly("MATH_K12", "PHYSICS_K12");
        assertThat(loaded.personalityTags()).containsExactly("内向", "专注");
        assertThat(loaded.learningGoal()).isEqualTo("巩固数学基础，冲刺期末");
        assertThat(loaded.budgetMin()).isEqualTo(10000L);
        assertThat(loaded.budgetMax()).isEqualTo(20000L);
        assertThat(loaded.timeSlots()).isEqualTo(timeSlots);
        assertThat(loaded.mode()).isEqualTo("OFFLINE");
        assertThat(loaded.locationRef()).isEqualTo("LOC-ABCDEF0123456789ABCD");
        assertThat(loaded.status()).isEqualTo("ACTIVE");
        assertThat(loaded.createdAt()).isNotNull();
    }

    @Test
    void duplicateStudentVersionOrDemandNoRejectedByDatabase() {
        long studentId = studentRepository.insert(adultStudent("ST202612010008", 9008L));
        demandRepository.insertNewVersion(demand(studentId, "D202612010900000000003", 1, null));

        assertThatThrownBy(() -> demandRepository.insertNewVersion(demand(studentId, "D202612010900000000003", 1, null)))
                .as("uk_student_version 冲突必须插入失败")
                .isInstanceOf(DuplicateKeyException.class);
        assertThatThrownBy(() -> studentRepository.insert(adultStudent("ST202612010008", 9009L)))
                .as("uk_student_no 必须拒绝重复业务编号")
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(demandRepository.countByStudentId(studentId)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- fixtures

    private static StudentProfile minorStudent(String studentNo, long guardianAccountId, String consentRef) {
        return new StudentProfile(null, studentNo, guardianAccountId, "PS-" + studentNo,
                "学生小明", "PRIMARY", "G1", true, consentRef, "ACTIVE", null);
    }

    private static StudentProfile adultStudent(String studentNo, long guardianAccountId) {
        return new StudentProfile(null, studentNo, guardianAccountId, "PS-" + studentNo,
                "学生" + studentNo.substring(studentNo.length() - 4), "ADULT", null,
                false, null, "ACTIVE", null);
    }

    private static DemandProfile demand(long studentId, String demandNo, int version, String locationRef) {
        return new DemandProfile(null, demandNo, studentId, version,
                List.of("MATH_K12"), List.of("内向"), "巩固数学基础", 10000L, 20000L,
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                "ONLINE", locationRef, true, "ACTIVE", null);
    }

    /**
     * db/domain 迁移位于 platform-bootstrap 模块源码目录（demand 不依赖 bootstrap，
     * 无法走 classpath），以相对工作目录定位；surefire 工作目录为 demand 模块根。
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
