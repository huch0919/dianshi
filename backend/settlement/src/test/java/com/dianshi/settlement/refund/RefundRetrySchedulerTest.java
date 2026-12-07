package com.dianshi.settlement.refund;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.dianshi.common.mq.JdbcOutboxRepository;
import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.settlement.SettlementTestSupport;
import com.dianshi.settlement.port.CompensationTodoPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T112 验收（Testcontainers MySQL 8.0.36 + Flyway db/settlement）：
 * 按 next_retry_at 退避重试；连续失败达阈值置 manual_required=1 并生成
 * ops_case(REFUND_COMPENSATION)（经 CompensationTodoPort），重试期间不改订单状态。
 */
class RefundRetrySchedulerTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private static JdbcTemplate jdbcTemplate;
    private static RefundRecordRepository refundRepository;
    private static OutboxPublisher outboxPublisher;
    private static final List<String> compensationCalls = new ArrayList<>();
    private static RefundRetryScheduler scheduler;

    @BeforeAll
    static void bootstrap() {
        jdbcTemplate = SettlementTestSupport.jdbcTemplate();
        SettlementTestSupport.runSettlementMigrations(jdbcTemplate);
        createOutboxTable(jdbcTemplate);

        refundRepository = new RefundRecordRepository(jdbcTemplate);
        outboxPublisher = new OutboxPublisher(new JdbcOutboxRepository(jdbcTemplate),
                (topic, aggregateNo, payload) -> { }, OBJECT_MAPPER, 10);
        CompensationTodoPort port = (refundNo, failCode) -> {
            compensationCalls.add(refundNo + ":" + failCode);
            return "CASE-RETRY";
        };
        scheduler = new RefundRetryScheduler(refundRepository, outboxPublisher, port, 3, 120, true);
    }

    @BeforeEach
    void cleanTables() {
        SettlementTestSupport.cleanFundsTables(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM outbox_message");
        compensationCalls.clear();
    }

    @Test
    void dueFailedRefundIsRetriedAndPublishesRetryRequested() throws Exception {
        refundRepository.insert(refund("RF-RETRY-1", 1, NOW.minusSeconds(60), false));

        int retried = scheduler.retryDue(NOW);

        assertThat(retried).isEqualTo(1);
        RefundRecord record = refundRepository.findByIdemKey("O-RETRY-1:refund").orElseThrow();
        assertThat(record.status()).isEqualTo("PROCESSING");
        assertThat(record.retryCount()).isEqualTo(2);
        assertThat(record.nextRetryAt()).isNull();
        assertThat(record.manualRequired()).isFalse();

        Map<String, Object> event = jdbcTemplate.queryForMap(
                "SELECT event_type, aggregate_no, payload FROM outbox_message "
                        + "WHERE event_type = 'REFUND_RETRY_REQUESTED'");
        assertThat(event.get("aggregate_no")).isEqualTo("RF-RETRY-1");
        com.fasterxml.jackson.databind.JsonNode payload =
                OBJECT_MAPPER.readTree(String.valueOf(event.get("payload")));
        assertThat(payload.path("attempt").asInt()).isEqualTo(2);
        assertThat(payload.path("refundNo").asText()).isEqualTo("RF-RETRY-1");
        assertThat(payload.path("orderNo").asText()).isEqualTo("O-RETRY-1");
        assertThat(compensationCalls).isEmpty();
    }

    @Test
    void thirdFailureMarksManualAndOpensCompensationCase() {
        // retryCount=2：本次再失败即达到 maxAttempts=3
        refundRepository.insert(refund("RF-RETRY-2", 2, NOW.minusSeconds(60), false));

        int retried = scheduler.retryDue(NOW);

        assertThat(retried).isZero();
        RefundRecord record = refundRepository.findByIdemKey("O-RETRY-2:refund").orElseThrow();
        assertThat(record.status()).as("转人工后保持 FAILED，不静默终止").isEqualTo("FAILED");
        assertThat(record.manualRequired()).isTrue();
        assertThat(record.opsCaseNo()).isEqualTo("CASE-RETRY");
        assertThat(compensationCalls).containsExactly("RF-RETRY-2:INSUFFICIENT_BALANCE");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_message WHERE event_type = 'REFUND_RETRY_REQUESTED'",
                Integer.class)).isZero();
    }

    @Test
    void manualOrNotYetDueRefundsAreSkipped() {
        refundRepository.insert(refund("RF-SKIP-1", 1, NOW.plusSeconds(600), false));
        refundRepository.insert(refund("RF-SKIP-2", 1, NOW.minusSeconds(60), true));

        assertThat(scheduler.retryDue(NOW)).isZero();
        assertThat(compensationCalls).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_message", Integer.class)).isZero();
    }

    private static RefundRecord refund(String refundNo, int retryCount, Instant nextRetryAt,
                                       boolean manualRequired) {
        return new RefundRecord(null, refundNo, "O-RETRY-" + refundNo.substring(refundNo.length() - 1),
                null, null, 5000, "EFFECT", "FAILED", null,
                "O-RETRY-" + refundNo.substring(refundNo.length() - 1) + ":refund",
                retryCount, nextRetryAt, "INSUFFICIENT_BALANCE", manualRequired, null, Instant.now());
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
