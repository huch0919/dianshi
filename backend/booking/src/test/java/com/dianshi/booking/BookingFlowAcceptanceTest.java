package com.dianshi.booking;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import com.dianshi.booking.app.LessonConfirmService;
import com.dianshi.booking.app.LessonFinishService;
import com.dianshi.booking.app.LessonView;
import com.dianshi.booking.app.TeacherLessonView;
import com.dianshi.booking.domain.Lesson;
import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.event.RefundEventListener;
import com.dianshi.booking.event.RefundFailedEventListener;
import com.dianshi.booking.event.SettlementEventListener;
import com.dianshi.booking.job.ConfirmTimeoutJob;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.booking.statemachine.OrderStates;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.common.idempotency.IdempotencyStore;
import com.dianshi.common.idempotency.JdbcIdempotencyRepository;
import com.dianshi.common.mq.JdbcOutboxRepository;
import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.demand.student.StudentProfileRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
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
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * M4 booking 侧真库验收（T056/T057/T059/T097/T098，Testcontainers MySQL 8.0.36 + Flyway db/domain）：
 * 完课截止时间、消课确认 outbox、超时转仲裁、结算事件回写状态、退款事件回写状态。
 */
@Testcontainers
class BookingFlowAcceptanceTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());
    private static final Instant START = Instant.parse("2026-12-09T18:00:00Z");
    private static final Instant END = Instant.parse("2026-12-09T19:00:00Z");
    private static final Instant DEADLINE = END.plus(48, ChronoUnit.HOURS);

    private static JdbcTemplate jdbcTemplate;
    private static LessonRepository lessonRepository;
    private static OrderRepository orderRepository;
    private static LessonFinishService finishService;
    private static LessonConfirmService confirmService;
    private static ConfirmTimeoutJob timeoutJob;
    private static SettlementEventListener settlementListener;
    private static RefundEventListener refundListener;
    private static RefundFailedEventListener refundFailedListener;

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
        lessonRepository = new LessonRepository(jdbcTemplate);
        orderRepository = new OrderRepository(jdbcTemplate);

        TeacherRepository teacherRepository = mock(TeacherRepository.class);
        StudentProfileRepository studentRepository = mock(StudentProfileRepository.class);
        when(teacherRepository.findIdByAccountId(9L)).thenReturn(Optional.of(201L));
        when(studentRepository.findById(101L)).thenReturn(Optional.empty());
        finishService = new LessonFinishService(lessonRepository, studentRepository, teacherRepository, 48);
        timeoutJob = new ConfirmTimeoutJob(lessonRepository, true);

        IdempotencyEngine idempotencyEngine = new IdempotencyEngine(
                new JdbcIdempotencyRepository(jdbcTemplate), new MemoryIdempotencyStore(), MAPPER, 60, 24);
        OutboxPublisher outboxPublisher = new OutboxPublisher(
                new JdbcOutboxRepository(jdbcTemplate), (topic, aggregateNo, payload) -> { }, MAPPER, 10);
        confirmService = new LessonConfirmService(orderRepository, lessonRepository,
                idempotencyEngine, outboxPublisher, MAPPER);

        settlementListener = new SettlementEventListener(lessonRepository, orderRepository);
        refundListener = new RefundEventListener(orderRepository);
        refundFailedListener = new RefundFailedEventListener(refundListener);
    }

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM lesson");
        jdbcTemplate.update("DELETE FROM `order`");
        jdbcTemplate.update("DELETE FROM outbox_message");
        jdbcTemplate.update("DELETE FROM idempotency_record");
    }

    // ---------------------------------------------------------------- T056

    @Test
    void finishAdvancesToPendingConfirmWith48hDeadline() {
        lessonRepository.insert(lesson("L-FIN-1", "O-FIN-1", 1, LessonStates.SCHEDULED, DEADLINE));
        Instant before = Instant.now();

        TeacherLessonView view = finishService.finish("L-FIN-1", 9L);

        assertThat(view.status()).isEqualTo("PENDING_CONFIRM");
        long deadlineMinutes = Duration.between(before, view.confirmDeadline()).toMinutes();
        assertThat(deadlineMinutes).as("confirm_deadline = finished_at + 48h")
                .isBetween(2878L, 2882L);
        Lesson stored = lessonRepository.findByLessonNo("L-FIN-1").orElseThrow();
        assertThat(stored.status()).isEqualTo(LessonStates.PENDING_CONFIRM);
        assertThat(stored.confirmDeadline()).isEqualTo(view.confirmDeadline());
    }

    // ---------------------------------------------------------------- T057

    @Test
    void confirmWritesLessonConfirmedOutboxAndIsIdempotent() throws Throwable {
        orderRepository.insert(order("O-CONF-1", 2, OrderStates.IN_ESCROW));
        lessonRepository.insert(lesson("L-CONF-1", "O-CONF-1", 1, LessonStates.PENDING_CONFIRM, DEADLINE));

        LessonView first = confirmService.confirm("O-CONF-1", "L-CONF-1", "", 42L);
        LessonView second = confirmService.confirm("O-CONF-1", "L-CONF-1", "", 42L);

        assertThat(first.status()).isEqualTo("CONFIRMED");
        assertThat(second.status()).isEqualTo("CONFIRMED");
        assertThat(lessonRepository.findByLessonNo("L-CONF-1").orElseThrow().status())
                .isEqualTo(LessonStates.CONFIRMED);

        List<Map<String, Object>> events = jdbcTemplate.queryForList(
                "SELECT event_type, aggregate_no, payload FROM outbox_message WHERE event_type = 'LESSON_CONFIRMED'");
        assertThat(events).as("重复确认不重复发事件").hasSize(1);
        assertThat(events.get(0).get("aggregate_no")).isEqualTo("L-CONF-1");
        assertThat(String.valueOf(events.get(0).get("payload")))
                .contains("\"unitPrice\": 10000").contains("\"platformFeeBps\": 1000");
    }

    // ---------------------------------------------------------------- T059

    @Test
    void overduePendingConfirmBecomesArbitrationWithoutSettlementEvent() {
        lessonRepository.insert(lesson("L-OVER-1", "O-OVER-1", 1, LessonStates.PENDING_CONFIRM,
                Instant.parse("2026-12-01T00:00:00Z")));

        int moved = timeoutJob.arbitrateOverdue(Instant.parse("2026-12-10T00:00:00Z"));

        assertThat(moved).isEqualTo(1);
        assertThat(lessonRepository.findByLessonNo("L-OVER-1").orElseThrow().status())
                .isEqualTo(LessonStates.PENDING_ARBITRATION);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_message", Integer.class))
                .as("转仲裁既不结算也不退款：零事件").isZero();
    }

    // ---------------------------------------------------------------- T097

    @Test
    void settlementCompletedAdvancesLessonAndOrderIdempotently() {
        orderRepository.insert(order("O-SET-1", 2, OrderStates.IN_ESCROW));
        lessonRepository.insert(lesson("L-SET-1", "O-SET-1", 1, LessonStates.CONFIRMED, DEADLINE));
        lessonRepository.insert(lesson("L-SET-2", "O-SET-1", 2, LessonStates.SCHEDULED, DEADLINE));

        settlementListener.handle(settleCompleted("O-SET-1", "L-SET-1"));
        assertThat(lessonRepository.findByLessonNo("L-SET-1").orElseThrow().status())
                .isEqualTo(LessonStates.SETTLED);
        assertThat(orderRepository.findByOrderNo("O-SET-1").orElseThrow().status())
                .isEqualTo(OrderStates.PARTIALLY_CONSUMED);

        // 重复投递不改变已到状态
        settlementListener.handle(settleCompleted("O-SET-1", "L-SET-1"));
        assertThat(orderRepository.findByOrderNo("O-SET-1").orElseThrow().status())
                .isEqualTo(OrderStates.PARTIALLY_CONSUMED);

        // 第二节确认并结算后订单完成（先落中间态再 COMPLETED）
        lessonRepository.updateStatus("L-SET-2", LessonStates.SCHEDULED, LessonStates.FINISHED);
        lessonRepository.markFinished("L-SET-2", Instant.now(), DEADLINE);
        lessonRepository.markConfirmed("L-SET-2", Instant.now());
        settlementListener.handle(settleCompleted("O-SET-1", "L-SET-2"));
        assertThat(lessonRepository.findByLessonNo("L-SET-2").orElseThrow().status())
                .isEqualTo(LessonStates.SETTLED);
        assertThat(orderRepository.findByOrderNo("O-SET-1").orElseThrow().status())
                .isEqualTo(OrderStates.COMPLETED);
    }

    @Test
    void outOfOrderSettlementEventDoesNotSkipLessonState() {
        orderRepository.insert(order("O-SET-2", 2, OrderStates.IN_ESCROW));
        lessonRepository.insert(lesson("L-SET-3", "O-SET-2", 1, LessonStates.SCHEDULED, DEADLINE));

        settlementListener.handle(settleCompleted("O-SET-2", "L-SET-3"));

        assertThat(lessonRepository.findByLessonNo("L-SET-3").orElseThrow().status())
                .as("乱序事件不得把未确认课次直接推进 SETTLED").isEqualTo(LessonStates.SCHEDULED);
        assertThat(orderRepository.findByOrderNo("O-SET-2").orElseThrow().status())
                .as("订单只推进到中间态，不跳过").isEqualTo(OrderStates.PARTIALLY_CONSUMED);
    }

    // ---------------------------------------------------------------- T098

    @Test
    void refundEventsAdvanceOrderOnceAndFailureKeepsRefunding() {
        orderRepository.insert(order("O-REF-1", 2, OrderStates.REFUNDING));
        orderRepository.insert(order("O-REF-2", 2, OrderStates.REFUNDING));

        refundListener.handle(refundEvent("REFUND_COMPLETED", "O-REF-1", "RF-1"));
        refundListener.handle(refundEvent("REFUND_COMPLETED", "O-REF-1", "RF-1"));
        assertThat(orderRepository.findByOrderNo("O-REF-1").orElseThrow().status())
                .as("同一 refundNo 重复消费只生效一次").isEqualTo(OrderStates.REFUNDED);

        refundFailedListener.handle(refundEvent("REFUND_FAILED", "O-REF-2", "RF-2"));
        assertThat(orderRepository.findByOrderNo("O-REF-2").orElseThrow().status())
                .as("退款失败保持 REFUNDING 等待补偿").isEqualTo(OrderStates.REFUNDING);
    }

    // ---------------------------------------------------------------- fixtures & helpers

    private static JsonNode settleCompleted(String orderNo, String lessonNo) {
        return MAPPER.createObjectNode()
                .put("eventType", "SETTLE_COMPLETED")
                .put("orderNo", orderNo)
                .put("lessonNo", lessonNo)
                .put("netAmount", 8800)
                .put("platformFee", 1200);
    }

    private static JsonNode refundEvent(String type, String orderNo, String refundNo) {
        return MAPPER.createObjectNode()
                .put("eventType", type)
                .put("orderNo", orderNo)
                .put("refundNo", refundNo)
                .put("failCode", "REFUND_FAILED".equals(type) ? "INSUFFICIENT_BALANCE" : null);
    }

    private static Order order(String orderNo, int packageLessons, OrderStates status) {
        return new Order(null, orderNo, 42L, 101L, 201L, packageLessons, 10000,
                10000L * packageLessons, 1000, "T1", status, null, null, null, Instant.now());
    }

    private static Lesson lesson(String lessonNo, String orderNo, int seq, LessonStates status, Instant deadline) {
        return new Lesson(null, lessonNo, orderNo, seq, 201L, 101L, null,
                START, END, "ONLINE", null, deadline, null, status, null, null, null, null);
    }

    /** 幂等缓存端口的内存实现（测试不依赖 Redis）。 */
    private static final class MemoryIdempotencyStore implements IdempotencyStore {
        private final Map<String, String> locks = new ConcurrentHashMap<>();
        private final Map<String, String> results = new HashMap<>();

        @Override
        public boolean acquire(String lockKey, String requestHash, Duration ttl) {
            return locks.putIfAbsent(lockKey, requestHash) == null;
        }

        @Override
        public String lockHash(String lockKey) {
            return locks.get(lockKey);
        }

        @Override
        public void putResult(String resultRef, String payload, Duration ttl) {
            results.put(resultRef, payload);
        }

        @Override
        public Optional<String> getResult(String resultRef) {
            return Optional.ofNullable(results.get(resultRef));
        }

        @Override
        public void release(String lockKey) {
            locks.remove(lockKey);
        }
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
