package com.dianshi.booking.domain;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import com.dianshi.booking.statemachine.OrderStates;
import com.dianshi.booking.statemachine.TrialStates;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.IllegalStateTransitionException;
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
 * T044/T047/T109：trial_lesson / {@code order} / trial_review 迁移与仓储验收。
 * Testcontainers MySQL 8.0.36 上执行 Flyway db/domain 全量迁移（V1–V9 全部应用成功即验证迁移合法），
 * 再验证仓储回读、唯一约束、CHECK 约束、乐观推进与爽约三列落库。
 */
@Testcontainers
class TrialOrderRepositoryTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            // Testcontainers 的 MySQL 默认开启 binlog；V2 的 append-only 触发器需要放开该限制
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static final Instant START = Instant.parse("2026-12-02T10:00:00Z");
    private static final Instant END = Instant.parse("2026-12-02T11:00:00Z");
    private static final Instant JUDGED_AT = Instant.parse("2026-12-02T10:05:00Z");

    private static JdbcTemplate jdbcTemplate;
    private static TrialLessonRepository trialRepository;
    private static OrderRepository orderRepository;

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
        trialRepository = new TrialLessonRepository(jdbcTemplate);
        orderRepository = new OrderRepository(jdbcTemplate);
    }

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM trial_review");
        jdbcTemplate.update("DELETE FROM trial_lesson");
        jdbcTemplate.update("DELETE FROM `order`");
        jdbcTemplate.update("DELETE FROM teacher");
    }

    @Test
    void flywayAppliesAllDomainMigrationsUpToV9() {
        List<Map<String, Object>> history = jdbcTemplate.queryForList(
                "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank");
        // 全量 V1~V9 必须全部应用成功
        assertThat(history.stream().map(row -> String.valueOf(row.get("version"))))
                .containsSubsequence("1", "2", "3", "4", "5", "6", "7", "8", "9");
        assertThat(history).allSatisfy(row -> assertThat(row.get("success")).isEqualTo(Boolean.TRUE));
    }

    // ---------------------------------------------------------------- trial_lesson

    @Test
    void trialInsertThenReadBackRoundTripsEveryField() {
        trialRepository.insert(new TrialLesson(null, "TR1", 101L, 201L, "M1",
                START, END, "ONLINE", 7500L, TrialStates.BOOKED, true, null, null, null, null));

        TrialLesson loaded = trialRepository.findByTrialNo("TR1").orElseThrow();
        assertThat(loaded.id()).isNotNull();
        assertThat(loaded.trialNo()).isEqualTo("TR1");
        assertThat(loaded.studentId()).isEqualTo(101L);
        assertThat(loaded.teacherId()).isEqualTo(201L);
        assertThat(loaded.matchNo()).isEqualTo("M1");
        assertThat(loaded.scheduledStart()).isEqualTo(START);
        assertThat(loaded.scheduledEnd()).isEqualTo(END);
        assertThat(loaded.mode()).isEqualTo("ONLINE");
        assertThat(loaded.price()).isEqualTo(7500L);
        assertThat(loaded.status()).isEqualTo(TrialStates.BOOKED);
        assertThat(loaded.discountUsed()).isTrue();
        assertThat(loaded.noShowParty()).as("未判爽约时三列均为空").isNull();
        assertThat(loaded.noShowAt()).isNull();
        assertThat(loaded.refundRatioBps()).isNull();
        assertThat(loaded.createdAt()).isNotNull();
        assertThat(trialRepository.findByTrialNo("TR-NOT-EXIST")).isEmpty();
    }

    @Test
    void duplicateStudentTeacherDiscountIsRejectedByDatabase() {
        trialRepository.insert(trial("TR1", 101L, 201L, true));
        assertThatThrownBy(() -> trialRepository.insert(trial("TR2", 101L, 201L, true)))
                .as("uk_student_teacher_discount 必须拒绝同师生第二次消耗试课优惠")
                .isInstanceOf(DuplicateKeyException.class);
        // 同 trial_no 不同师生同样被 uk_trial_no 拒绝
        assertThatThrownBy(() -> trialRepository.insert(trial("TR1", 102L, 201L, true)))
                .isInstanceOf(DuplicateKeyException.class);
        // 优惠未用（discount_used=0）不占唯一键，可再约
        trialRepository.insert(trial("TR3", 101L, 201L, false));
    }

    @Test
    void findByStudentIdAndTeacherIdLatestReturnsNewestRow() {
        trialRepository.insert(trial("TR1", 101L, 201L, true));
        trialRepository.insert(trial("TR2", 101L, 201L, false));
        assertThat(trialRepository.findByStudentIdAndTeacherIdLatest(101L, 201L).orElseThrow().trialNo())
                .isEqualTo("TR2");
        assertThat(trialRepository.findByStudentIdAndTeacherIdLatest(101L, 999L)).isEmpty();
    }

    @Test
    void listByTeacherAndTimeRangeReturnsOnlyOverlappingActiveTrials() {
        // A：BOOKED 与查询窗重叠；B：COMPLETED 重叠但已不算档期占用；C：BOOKED 完全错开
        trialRepository.insert(trial("TRA", 101L, 201L, true));
        trialRepository.insert(overlapCompleted("TRB", 102L, 201L));
        trialRepository.insert(disjoint("TRC", 103L, 201L));

        List<TrialLesson> busy = trialRepository.listByTeacherAndTimeRange(201L, START, END);
        assertThat(busy).extracting(TrialLesson::trialNo).containsExactly("TRA");

        assertThat(trialRepository.listByStudentAndTimeRange(101L, START, END))
                .extracting(TrialLesson::trialNo).containsExactly("TRA");
        assertThat(trialRepository.listByStudentAndTimeRange(102L, START, END))
                .as("COMPLETED 不再占用学生档期").isEmpty();
    }

    @Test
    void updateStatusAdvancesOnlyFromMatchingStatus() {
        trialRepository.insert(trial("TR1", 101L, 201L, true));
        assertThat(trialRepository.updateStatus("TR1", TrialStates.BOOKED, TrialStates.STARTED)).isEqualTo(1);
        assertThat(trialRepository.updateStatus("TR1", TrialStates.BOOKED, TrialStates.STARTED))
                .as("from 条件不再命中，乐观推进返回 0")
                .isZero();
        assertThat(trialRepository.findByTrialNo("TR1").orElseThrow().status()).isEqualTo(TrialStates.STARTED);
        assertThat(trialRepository.updateStatus("TR-UNKNOWN", TrialStates.BOOKED, TrialStates.STARTED)).isZero();
    }

    @Test
    void markNoShowWritesPartyAtAndRatioAndAdvancesStatus() {
        trialRepository.insert(trial("TR1", 101L, 201L, true));
        trialRepository.insert(trial("TR2", 102L, 201L, true));

        trialRepository.markNoShow("TR1", NoShowParty.TEACHER, JUDGED_AT, 10000);
        TrialLesson teacherNoShow = trialRepository.findByTrialNo("TR1").orElseThrow();
        assertThat(teacherNoShow.status()).isEqualTo(TrialStates.NO_SHOW_TEACHER);
        assertThat(teacherNoShow.noShowParty()).isEqualTo("TEACHER");
        assertThat(teacherNoShow.noShowAt()).isEqualTo(JUDGED_AT);
        assertThat(teacherNoShow.refundRatioBps()).isEqualTo(10000);

        trialRepository.markNoShow("TR2", NoShowParty.GUARDIAN, JUDGED_AT, 5000);
        TrialLesson guardianNoShow = trialRepository.findByTrialNo("TR2").orElseThrow();
        assertThat(guardianNoShow.status()).isEqualTo(TrialStates.NO_SHOW_GUARDIAN);
        assertThat(guardianNoShow.refundRatioBps()).isEqualTo(5000);
    }

    @Test
    void markNoShowGuardRejectsNonActiveTrialStates() {
        trialRepository.insert(trial("TR1", 101L, 201L, true));
        assertThatThrownBy(() -> trialRepository.markNoShow("TR-UNKNOWN", NoShowParty.TEACHER, JUDGED_AT, 10000))
                .isInstanceOf(BusinessException.class);
        trialRepository.updateStatus("TR1", TrialStates.BOOKED, TrialStates.STARTED);
        trialRepository.updateStatus("TR1", TrialStates.STARTED, TrialStates.COMPLETED);
        assertThatThrownBy(() -> trialRepository.markNoShow("TR1", NoShowParty.TEACHER, JUDGED_AT, 10000))
                .as("COMPLETED 不可再判爽约：状态迁移守卫拒绝")
                .isInstanceOf(IllegalStateTransitionException.class);
    }

    @Test
    void markCanceledAdvancesBookedToCanceledWithRatio() {
        trialRepository.insert(trial("TR1", 101L, 201L, true));
        trialRepository.markCanceled("TR1", 10000);
        TrialLesson canceled = trialRepository.findByTrialNo("TR1").orElseThrow();
        assertThat(canceled.status()).isEqualTo(TrialStates.CANCELED);
        assertThat(canceled.refundRatioBps()).isEqualTo(10000);
    }

    @Test
    void refundRatioAcceptsOnlyZeroHalfOrFull() {
        // no_show 三值 0 / 5000 / 10000 均可写
        trialRepository.insert(trial("TR0", 101L, 201L, true));
        trialRepository.insert(trial("TR5000", 102L, 201L, true));
        trialRepository.insert(trial("TR10000", 103L, 201L, true));
        trialRepository.markNoShow("TR0", NoShowParty.TEACHER, JUDGED_AT, 0);
        trialRepository.markNoShow("TR5000", NoShowParty.GUARDIAN, JUDGED_AT, 5000);
        trialRepository.markNoShow("TR10000", NoShowParty.TEACHER, JUDGED_AT, 10000);
        assertThat(trialRepository.findByTrialNo("TR0").orElseThrow().refundRatioBps()).isZero();

        // 7777 被 CHECK ck_trial_refund_ratio 拒绝
        trialRepository.insert(trial("TR7777", 104L, 201L, true));
        assertThatThrownBy(() -> trialRepository.markNoShow("TR7777", NoShowParty.TEACHER, JUDGED_AT, 7777))
                .hasStackTraceContaining("ck_trial_refund_ratio");
    }

    // ---------------------------------------------------------------- order

    @Test
    void orderInsertRoundTripsSnapshot() {
        orderRepository.insert(order("O1", 899));
        Order loaded = orderRepository.findByOrderNo("O1").orElseThrow();
        assertThat(loaded.id()).isNotNull();
        assertThat(loaded.orderNo()).isEqualTo("O1");
        assertThat(loaded.guardianAccountId()).isEqualTo(777L);
        assertThat(loaded.studentId()).isEqualTo(101L);
        assertThat(loaded.teacherId()).isEqualTo(201L);
        assertThat(loaded.packageLessons()).isEqualTo(20);
        assertThat(loaded.unitPrice()).isEqualTo(15000L);
        assertThat(loaded.totalAmount()).isEqualTo(300000L);
        assertThat(loaded.platformFeeBps()).isEqualTo(899);
        assertThat(loaded.feeTier()).isEqualTo("T2");
        assertThat(loaded.status()).isEqualTo(OrderStates.CREATED);
        assertThat(loaded.paidAt()).as("未支付时 paid_at 为空").isNull();
        assertThat(loaded.escrowTxnNo()).isNull();
        assertThat(loaded.closedReason()).isNull();
        assertThat(loaded.createdAt()).isNotNull();
        assertThat(orderRepository.findByOrderNo("O-NOT-EXIST")).isEmpty();
    }

    @Test
    void orderPlatformFeeBpsEnforcedBetween800And1200() {
        assertThatThrownBy(() -> orderRepository.insert(order("O799", 799)))
                .as("platform_fee_bps=799 被 CHECK ck_order_fee_bps 拒绝")
                .hasStackTraceContaining("ck_order_fee_bps");
        assertThatThrownBy(() -> orderRepository.insert(order("O1201", 1201)))
                .as("platform_fee_bps=1201 被 CHECK ck_order_fee_bps 拒绝")
                .hasStackTraceContaining("ck_order_fee_bps");
        orderRepository.insert(order("O899", 899));
        orderRepository.insert(order("O1200", 1200));
        assertThat(orderRepository.findByOrderNo("O899")).isPresent();
        assertThat(orderRepository.findByOrderNo("O1200")).isPresent();
    }

    @Test
    void orderStatusAdvanceOptimisticAndEscrowTxnUpdate() {
        orderRepository.insert(order("O1", 1000));
        assertThat(orderRepository.updateStatus("O1", OrderStates.CREATED, OrderStates.PAID)).isEqualTo(1);
        Order paid = orderRepository.findByOrderNo("O1").orElseThrow();
        assertThat(paid.status()).isEqualTo(OrderStates.PAID);
        assertThat(paid.paidAt()).as("推进到 PAID 时补写 paid_at").isNotNull();

        assertThat(orderRepository.updateStatus("O1", OrderStates.CREATED, OrderStates.PAID))
                .as("from 条件不再命中返回 0")
                .isZero();
        assertThat(orderRepository.updateStatus("O1", OrderStates.PAID, OrderStates.IN_ESCROW)).isEqualTo(1);
        assertThat(orderRepository.updateEscrowTxnNo("O1", "TXN-9")).isEqualTo(1);

        Order escrowed = orderRepository.findByOrderNo("O1").orElseThrow();
        assertThat(escrowed.status()).isEqualTo(OrderStates.IN_ESCROW);
        assertThat(escrowed.escrowTxnNo()).isEqualTo("TXN-9");
        assertThat(orderRepository.updateEscrowTxnNo("O-UNKNOWN", "TXN")).isZero();
    }

    @Test
    void orderUnitPriceSnapshotSurvivesTeacherPriceChange() {
        jdbcTemplate.update("""
                INSERT INTO teacher (teacher_no, account_id, display_name, real_name_ref, grade_band,
                                     teach_years, price_per_lesson)
                VALUES ('T202612020001', 9001, '快照老师', 'PREF-9001', 'JUNIOR', 3, 15000)
                """);
        orderRepository.insert(order("O1", 1000));
        jdbcTemplate.update("UPDATE teacher SET price_per_lesson = 25000 WHERE teacher_no = 'T202612020001'");

        assertThat(orderRepository.findByOrderNo("O1").orElseThrow().unitPrice())
                .as("教师改价后历史订单 unit_price 快照不变")
                .isEqualTo(15000L);
    }

    // ---------------------------------------------------------------- fixtures

    private static TrialLesson trial(String trialNo, long studentId, long teacherId, boolean discountUsed) {
        return new TrialLesson(null, trialNo, studentId, teacherId, null,
                START, END, "ONLINE", 7500L, TrialStates.BOOKED, discountUsed, null, null, null, null);
    }

    private static TrialLesson overlapCompleted(String trialNo, long studentId, long teacherId) {
        return new TrialLesson(null, trialNo, studentId, teacherId, null,
                START, END, "ONLINE", 7500L, TrialStates.COMPLETED, true, null, null, null, null);
    }

    private static TrialLesson disjoint(String trialNo, long studentId, long teacherId) {
        return new TrialLesson(null, trialNo, studentId, teacherId, null,
                START.plusSeconds(7200), END.plusSeconds(7200), "ONLINE", 7500L,
                TrialStates.BOOKED, true, null, null, null, null);
    }

    private static Order order(String orderNo, int platformFeeBps) {
        return new Order(null, orderNo, 777L, 101L, 201L, 20, 15000L, 300000L,
                platformFeeBps, "T2", OrderStates.CREATED, null, null, null, null);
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
