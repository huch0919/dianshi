package com.dianshi.reputation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.common.idempotency.IdempotencyStore;
import com.dianshi.common.idempotency.JdbcIdempotencyRepository;
import com.dianshi.reputation.app.ReviewService;
import com.dianshi.reputation.audit.ReputationAuditListener;
import com.dianshi.reputation.credit.CreditEvent;
import com.dianshi.reputation.credit.CreditLedger;
import com.dianshi.reputation.credit.JdbcCreditLedgerRepository;
import com.dianshi.reputation.domain.JdbcReviewRepository;
import com.dianshi.reputation.domain.Review;
import com.dianshi.reputation.domain.ReviewScores;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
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
 * M5 评价域真库验收（T066/T067/T068，Testcontainers MySQL 8.0.36 + Flyway db/domain）：
 * 评价提交幂等、一单一评唯一约束、权重/积分审计留痕。
 */
@Testcontainers
class ReputationDbAcceptanceTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());
    private static final long TEACHER_ID = 201L;
    private static final long GUARDIAN_ACCOUNT = 42L;

    private static JdbcTemplate jdbcTemplate;
    private static JdbcReviewRepository reviewRepository;
    private static ReviewService reviewService;
    private static ReputationAuditListener auditListener;
    private static CreditLedger creditLedger;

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
        reviewRepository = new JdbcReviewRepository(jdbcTemplate);
        auditListener = new ReputationAuditListener(new AuditLogWriter(jdbcTemplate), MAPPER);
        IdempotencyEngine engine = new IdempotencyEngine(
                new JdbcIdempotencyRepository(jdbcTemplate), new MemoryIdempotencyStore(), MAPPER, 60, 24);
        reviewService = new ReviewService(reviewRepository, engine, auditListener);
        creditLedger = new CreditLedger(new JdbcCreditLedgerRepository(jdbcTemplate), auditListener);
    }

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM review");
        // audit_log 有 append-only 触发器，清库用 TRUNCATE（不触发 BEFORE DELETE）
        jdbcTemplate.execute("TRUNCATE TABLE audit_log");
        jdbcTemplate.update("DELETE FROM idempotency_record");
        jdbcTemplate.execute("TRUNCATE TABLE credit_event");
        jdbcTemplate.execute("TRUNCATE TABLE credit_snapshot");
    }

    // ---------------------------------------------------------------- T066

    @Test
    void duplicateSubmitReplaysFirstResponseWithoutNewRow() throws Throwable {
        ReviewService.ReviewRequest request = request("O-M5-1", "L-M5-1");

        Review first = reviewService.submit(request, "idem-review-1", Review.ReviewerRole.GUARDIAN,
                GUARDIAN_ACCOUNT, "L-M5-1");
        Review second = reviewService.submit(request, "idem-review-1", Review.ReviewerRole.GUARDIAN,
                GUARDIAN_ACCOUNT, "L-M5-1");

        assertThat(second.reviewNo()).as("幂等重放响应与首次一致").isEqualTo(first.reviewNo());
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM review", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE action = 'REVIEW_SUBMITTED'", Integer.class))
                .as("重复提交不重复留痕").isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT teacher_id FROM review WHERE lesson_no = 'L-M5-1'", Long.class)).isEqualTo(TEACHER_ID);
    }

    // ---------------------------------------------------------------- T068

    @Test
    void ukOrderReviewerRejectsSecondReviewForSameLessonAndReviewer() {
        reviewRepository.save(review("RV-1", "L-M5-2"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT teacher_id FROM review WHERE review_no = 'RV-1'", Long.class))
                .as("冗余 teacher_id 支持按教师聚合").isEqualTo(TEACHER_ID);

        assertThatThrownBy(() -> reviewRepository.save(review("RV-2", "L-M5-2")))
                .as("uk_order_reviewer 冲突：同课次同角色同账号二次插入失败")
                .isInstanceOf(DuplicateKeyException.class);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM review", Integer.class)).isEqualTo(1);
    }

    // ---------------------------------------------------------------- T067

    @Test
    void weightAdjustmentAndCreditChangeAreAuditedWithReason() throws Throwable {
        Review saved = reviewService.submit(request("O-M5-3", "L-M5-3"), "idem-review-3",
                Review.ReviewerRole.GUARDIAN, GUARDIAN_ACCOUNT, "L-M5-3");
        auditListener.weightAdjusted(saved.reviewNo(), 10000, null, 2000, "RELATED_PARTY");

        Map<String, Object> weightAudit = jdbcTemplate.queryForMap(
                "SELECT `after` FROM audit_log WHERE action = 'REVIEW_WEIGHT_ADJUSTED'");
        JsonNode weightAfter = MAPPER.readTree(String.valueOf(weightAudit.get("after")));
        assertThat(weightAfter.path("weight_bps").asInt()).isEqualTo(2000);
        assertThat(weightAfter.path("weight_reason").asText())
                .as("权重下调审计必须含 reason 码").isEqualTo("RELATED_PARTY");

        creditLedger.append(TEACHER_ID, CreditEvent.CreditEventType.LESSON_DONE, "L-M5-3", 10, Instant.now());

        Map<String, Object> creditAudit = jdbcTemplate.queryForMap(
                "SELECT `after` FROM audit_log WHERE action = 'CREDIT_EVENT_APPENDED'");
        JsonNode creditAfter = MAPPER.readTree(String.valueOf(creditAudit.get("after")));
        assertThat(creditAfter.path("event_type").asText()).isEqualTo("LESSON_DONE");
        assertThat(creditAfter.path("source_no").asText()).isEqualTo("L-M5-3");
        assertThat(creditAfter.path("delta").asInt()).isEqualTo(10);
    }

    // ---------------------------------------------------------------- fixtures & helpers

    private static ReviewService.ReviewRequest request(String orderNo, String lessonNo) {
        return new ReviewService.ReviewRequest(orderNo, lessonNo, TEACHER_ID,
                new ReviewScores(5, 4, 3, 5), "讲解清晰，很有耐心", false);
    }

    private static Review review(String reviewNo, String lessonNo) {
        return new Review(null, reviewNo, "O-M5-2", lessonNo, TEACHER_ID,
                Review.ReviewerRole.GUARDIAN, GUARDIAN_ACCOUNT,
                new ReviewScores(5, 4, 3, 5), "很好", 10000, null, false,
                Review.ReviewStatus.PUBLISHED, Instant.now());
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
