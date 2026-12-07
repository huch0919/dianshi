package com.dianshi.settlement;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.dianshi.common.mq.JdbcOutboxRepository;
import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.settlement.audit.SettlementAuditListener;
import com.dianshi.settlement.ledger.LedgerRepository;
import com.dianshi.settlement.reconcile.ReconcileBatchRepository;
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
import static org.mockito.Mockito.mock;

/**
 * T062 幂等与并发专项验收（Testcontainers MySQL 8.0.36 + Flyway db/settlement）：
 * 重复确认、并发确认、MQ 重投、乱序投递下，{@code settlement_ledger} 的 LESSON_SETTLE 恒为 1 条。
 * <p>
 * 幂等由 {@code uk_idem} + {@code uk_lesson_entry} 双唯一键兜底：并发插入时后者冲突回滚，
 * 顺序重投由 {@code findByIdemKey} 命中直接跳过。
 */
class IdempotencyConcurrencyTest {

    private static JdbcTemplate jdbcTemplate;
    private static LedgerRepository ledgerRepository;
    private static SettleConsumer consumer;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeAll
    static void bootstrap() {
        jdbcTemplate = SettlementTestSupport.jdbcTemplate();
        SettlementTestSupport.runSettlementMigrations(jdbcTemplate);
        createOutboxTable(jdbcTemplate);

        ledgerRepository = new LedgerRepository(jdbcTemplate);
        OutboxPublisher outboxPublisher = new OutboxPublisher(
                new JdbcOutboxRepository(jdbcTemplate),
                (topic, aggregateNo, payload) -> { },
                new ObjectMapper(), 10);
        consumer = new SettleConsumer(ledgerRepository, outboxPublisher,
                mock(SettlementAuditListener.class), new ReconcileBatchRepository(jdbcTemplate),
                new TransactionTemplate(new DataSourceTransactionManager(jdbcTemplate.getDataSource())));
    }

    @BeforeEach
    void cleanTables() {
        SettlementTestSupport.cleanFundsTables(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM outbox_message");
        jdbcTemplate.update("DELETE FROM reconcile_batch");
    }

    @Test
    void concurrentConfirmationsProduceExactlyOneSettlementEntry() throws Exception {
        int concurrency = 8;
        ExecutorService pool = Executors.newFixedThreadPool(concurrency);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < concurrency; i++) {
                futures.add(pool.submit((Callable<Void>) () -> {
                    start.await();
                    try {
                        consumer.onLessonConfirmed(payload("ORD-C1", "LSN-C1", 10000, 1200));
                    } catch (RuntimeException ignored) {
                        // 并发冲突方按 uk_idem 回滚，由 MQ 重投后走幂等跳过
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(lessonSettleCount("LSN-C1"))
                .as("并发确认后 LESSON_SETTLE 恒为 1 条").isEqualTo(1);
        assertThat(platformFeeCount("LSN-C1")).isEqualTo(1);
        assertThat(outboxCount("SETTLE_COMPLETED", "LSN-C1"))
                .as("仅成功记账的一次发布 SETTLE_COMPLETED").isEqualTo(1);
    }

    @Test
    void redeliveredAndRepeatedEventsStaySingle() {
        for (int i = 0; i < 3; i++) {
            consumer.onLessonConfirmed(payload("ORD-C2", "LSN-C2", 8800, 1000));
        }
        assertThat(lessonSettleCount("LSN-C2")).isEqualTo(1);
        assertThat(sumAmount("LSN-C2", "LESSON_SETTLE")).isEqualTo(7920);
    }

    @Test
    void outOfOrderLessonEventsStillSettleEachLessonOnce() {
        // 先投后续课次事件，再投前一课次：结算按 lessonNo 独立记账，不依赖顺序
        consumer.onLessonConfirmed(payload("ORD-C3", "LSN-C3-2", 10000, 1200));
        consumer.onLessonConfirmed(payload("ORD-C3", "LSN-C3-1", 10000, 1200));
        consumer.onLessonConfirmed(payload("ORD-C3", "LSN-C3-1", 10000, 1200));

        assertThat(lessonSettleCount("LSN-C3-1")).isEqualTo(1);
        assertThat(lessonSettleCount("LSN-C3-2")).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM settlement_ledger WHERE order_no = 'ORD-C3' AND entry_type = 'LESSON_SETTLE'",
                Integer.class)).isEqualTo(2);
    }

    private JsonNode payload(String orderNo, String lessonNo, long unitPrice, int feeBps) {
        return objectMapper.createObjectNode()
                .put("eventType", "LESSON_CONFIRMED")
                .put("orderNo", orderNo)
                .put("lessonNo", lessonNo)
                .put("unitPrice", unitPrice)
                .put("platformFeeBps", feeBps);
    }

    private static int lessonSettleCount(String lessonNo) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM settlement_ledger WHERE lesson_no = ? AND entry_type = 'LESSON_SETTLE'",
                Integer.class, lessonNo);
    }

    private static int platformFeeCount(String lessonNo) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM settlement_ledger WHERE lesson_no = ? AND entry_type = 'PLATFORM_FEE'",
                Integer.class, lessonNo);
    }

    private static long sumAmount(String lessonNo, String entryType) {
        return jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0) FROM settlement_ledger WHERE lesson_no = ? AND entry_type = ?",
                Long.class, lessonNo, entryType);
    }

    private static int outboxCount(String eventType, String aggregateNo) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_message WHERE event_type = ? AND aggregate_no = ?",
                Integer.class, eventType, aggregateNo);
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
}
