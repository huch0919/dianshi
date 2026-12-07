package com.dianshi.settlement.reconcile;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.mq.JdbcOutboxRepository;
import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.settlement.SettlementTestSupport;
import com.dianshi.settlement.audit.SettlementAuditListener;
import com.dianshi.settlement.escrow.EscrowAccountRepository;
import com.dianshi.settlement.ledger.LedgerEntry;
import com.dianshi.settlement.ledger.LedgerRepository;
import com.dianshi.settlement.settle.SettleConsumer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T060 验收（Testcontainers MySQL 8.0.36 + Flyway db/settlement）：
 * 人为构造 1 分差异后 {@code reconcile_batch.status=DIFF}，审计写入 RECONCILE_DIFF，
 * 当日新结算被 SettleConsumer 阻断；账实一致时为 OK 且结算正常。
 */
class DailyReconcileJobTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private static final java.util.List<String> compensationCalls = new java.util.ArrayList<>();

    private static JdbcTemplate jdbcTemplate;
    private static EscrowAccountRepository accountRepository;
    private static LedgerRepository ledgerRepository;
    private static ReconcileBatchRepository batchRepository;
    private static DailyReconcileJob job;
    private static SettleConsumer settleConsumer;

    @BeforeAll
    static void bootstrap() {
        jdbcTemplate = SettlementTestSupport.jdbcTemplate();
        SettlementTestSupport.runSettlementMigrations(jdbcTemplate);
        createOutboxTable(jdbcTemplate);
        createAuditLogTable(jdbcTemplate);

        accountRepository = new EscrowAccountRepository(jdbcTemplate);
        ledgerRepository = new LedgerRepository(jdbcTemplate);
        batchRepository = new ReconcileBatchRepository(jdbcTemplate);

        SettlementAuditListener auditListener = new SettlementAuditListener(
                new AuditLogWriter(jdbcTemplate), OBJECT_MAPPER);
        job = new DailyReconcileJob(batchRepository, auditListener, (refundNo, failCode) -> {
            compensationCalls.add(refundNo + ":" + failCode);
            return "CASE-TEST";
        }, OBJECT_MAPPER, true);

        OutboxPublisher outboxPublisher = new OutboxPublisher(
                new JdbcOutboxRepository(jdbcTemplate),
                (topic, aggregateNo, payload) -> { },
                OBJECT_MAPPER, 10);
        settleConsumer = new SettleConsumer(ledgerRepository, outboxPublisher, auditListener,
                batchRepository,
                new TransactionTemplate(new DataSourceTransactionManager(jdbcTemplate.getDataSource())));
    }

    @BeforeEach
    void cleanTables() {
        SettlementTestSupport.cleanFundsTables(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM reconcile_batch");
        jdbcTemplate.update("DELETE FROM audit_log");
        jdbcTemplate.update("DELETE FROM outbox_message");
        compensationCalls.clear();
    }

    @Test
    void oneCentDiffMarksDiagAndBlocksSettlementForTheDay() throws Exception {
        // 账面：托管账户 total_in = 10000；台账：ESCROW_IN = 10001（人为 1 分差异）
        accountRepository.insertReturningId("ORD-RC-DIFF", 10000);
        accountRepository.applyDeposit("ORD-RC-DIFF", 10000);
        ledgerRepository.insert(new LedgerEntry("LE-RC-1", "ORD-RC-DIFF", null, "ESCROW_IN",
                1, 10001, null, "ESCROW", "TXN-RC-DIFF", "TXN-RC-DIFF:DEPOSIT", Instant.now()));

        DailyReconcileJob.ReconcileResult result = job.runFor(TODAY);

        assertThat(result.status()).isEqualTo("DIFF");
        assertThat(result.expectedAmount()).isEqualTo(10001);
        assertThat(result.actualAmount()).isEqualTo(10000);
        assertThat(result.diffAmount()).isEqualTo(1);

        Map<String, Object> batch = jdbcTemplate.queryForMap(
                "SELECT status, expected_amount, actual_amount, diff_amount FROM reconcile_batch WHERE biz_date = ?",
                java.sql.Date.valueOf(TODAY));
        assertThat(batch.get("status")).isEqualTo("DIFF");
        assertThat(((Number) batch.get("diff_amount")).longValue()).isEqualTo(1L);

        // 告警留痕：audit_log 收到 RECONCILE_DIFF（含差额）
        String auditAfter = jdbcTemplate.queryForObject(
                "SELECT `after` FROM audit_log WHERE action = 'RECONCILE_DIFF'", String.class);
        JsonNode audit = OBJECT_MAPPER.readTree(auditAfter);
        assertThat(audit.path("diffAmount").asLong()).isEqualTo(1);
        assertThat(audit.path("expectedAmount").asLong()).isEqualTo(10001);
        assertThat(audit.path("actualAmount").asLong()).isEqualTo(10000);

        // 差异自动补建人工补偿工单（T112）
        assertThat(compensationCalls).hasSize(1);
        assertThat(compensationCalls.get(0)).isEqualTo(result.batchNo() + ":RECONCILE_DIFF");

        // 当日新结算被阻断
        assertThatThrownBy(() -> settleConsumer.onLessonConfirmed(lessonConfirmed("ORD-RC-DIFF", "L-RC-1")))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).errorCode())
                        .isEqualTo(ErrorCode.CONFLICT))
                .hasMessageContaining("对账差异");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM settlement_ledger WHERE entry_type = 'LESSON_SETTLE'", Integer.class))
                .isZero();
    }

    @Test
    void balancedDayIsOkAndSettlementProceeds() {
        accountRepository.insertReturningId("ORD-RC-OK", 10000);
        accountRepository.applyDeposit("ORD-RC-OK", 10000);
        ledgerRepository.insert(new LedgerEntry("LE-RC-2", "ORD-RC-OK", null, "ESCROW_IN",
                1, 10000, null, "ESCROW", "TXN-RC-OK", "TXN-RC-OK:DEPOSIT", Instant.now()));

        DailyReconcileJob.ReconcileResult result = job.runFor(TODAY);

        assertThat(result.status()).isEqualTo("OK");
        assertThat(result.diffAmount()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_log WHERE action = 'RECONCILE_DIFF'", Integer.class)).isZero();
        assertThat(compensationCalls).as("账实一致不生成补偿工单").isEmpty();

        settleConsumer.onLessonConfirmed(lessonConfirmed("ORD-RC-OK", "L-RC-2"));
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM settlement_ledger WHERE lesson_no = 'L-RC-2' "
                        + "AND entry_type = 'LESSON_SETTLE'", Integer.class)).isEqualTo(1);
    }

    private static JsonNode lessonConfirmed(String orderNo, String lessonNo) {
        return OBJECT_MAPPER.createObjectNode()
                .put("eventType", "LESSON_CONFIRMED")
                .put("orderNo", orderNo)
                .put("lessonNo", lessonNo)
                .put("unitPrice", 10000)
                .put("platformFeeBps", 1200);
    }

    private static void createOutboxTable(JdbcTemplate jdbcTemplate) {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS outbox_message (
                    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                    event_type    VARCHAR(64)     NOT NULL,
                    aggregate_no  VARCHAR(64)     NOT NULL,
                    payload       JSON            NOT NULL,
                    status        VARCHAR(16)     NOT NULL,
                    retry_count   INT UNSIGNED    NOT NULL DEFAULT 0,
                    next_retry_at DATETIME(3)     NULL,
                    PRIMARY KEY (id),
                    KEY idx_status_retry (status, next_retry_at)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci
                """);
    }

    /** settlement 测试库内自建 audit_log（生产位于 ds_domain，审计为旁路）。 */
    private static void createAuditLogTable(JdbcTemplate jdbcTemplate) {
        jdbcTemplate.execute("""
                CREATE TABLE IF NOT EXISTS audit_log (
                    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
                    actor_account_id BIGINT UNSIGNED NULL,
                    actor_role       VARCHAR(16)     NOT NULL,
                    action           VARCHAR(64)     NOT NULL,
                    target_no        VARCHAR(64)     NULL,
                    `before`         JSON            NULL,
                    `after`          JSON            NULL,
                    reason           VARCHAR(255)    NULL,
                    created_at       DATETIME(3)     NOT NULL,
                    PRIMARY KEY (id),
                    KEY idx_target (target_no, created_at),
                    KEY idx_actor (actor_account_id, created_at)
                ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci
                """);
    }
}
