package com.dianshi.settlement.escrow;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.dianshi.common.error.GlobalExceptionHandler;
import com.dianshi.common.mq.JdbcOutboxRepository;
import com.dianshi.common.mq.OutboxMessage;
import com.dianshi.common.mq.OutboxPublisher;
import com.dianshi.settlement.SettlementTestSupport;
import com.dianshi.settlement.ledger.LedgerEntry;
import com.dianshi.settlement.ledger.LedgerRepository;
import com.dianshi.settlement.refund.RefundRecordRepository;
import com.dianshi.settlement.refund.TrialRefundService;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T099 托管回调验收（Testcontainers MySQL 8.0.36 + Flyway db/settlement，契约 internal-escrow-api.yaml）：
 * 签名缺失/错误/时间戳超 5 分钟/nonce 重放 → 401；同 escrowTxnNo 重推 → 200 且 duplicate=true 不重复记账；
 * 回调金额与 expected_total_cents 不一致 → process_status=FAILED 且不入账；
 * 先建账 + 正确回调 → 台账 1 行 ESCROW_IN/party=ESCROW/direction=1、balance=total_in、outbox 收到
 * SETTLE_ESCROW_DEPOSITED；refund-callback 完成退款单并发布 REFUND_COMPLETED。
 */
class EscrowCallbackTest {

    private static final String DEPOSIT_URL = "/internal/escrow/deposit-callback";
    private static final String REFUND_URL = "/internal/escrow/refund-callback";

    private static JdbcTemplate jdbcTemplate;
    private static EscrowAccountRepository accountRepository;
    private static LedgerRepository ledgerRepository;
    private static EscrowCallbackRepository callbackRepository;
    private static RefundRecordRepository refundRepository;
    private static TrialRefundService trialRefundService;
    private static MockMvc mockMvc;

    @BeforeAll
    static void bootstrapContainerAndWireStack() {
        jdbcTemplate = SettlementTestSupport.jdbcTemplate();
        SettlementTestSupport.runSettlementMigrations(jdbcTemplate);
        createOutboxTable(jdbcTemplate);

        accountRepository = new EscrowAccountRepository(jdbcTemplate);
        ledgerRepository = new LedgerRepository(jdbcTemplate);
        callbackRepository = new EscrowCallbackRepository(jdbcTemplate);
        refundRepository = new RefundRecordRepository(jdbcTemplate);

        OutboxPublisher outboxPublisher = new OutboxPublisher(
                new JdbcOutboxRepository(jdbcTemplate),
                (topic, aggregateNo, payload) -> { },
                new ObjectMapper().registerModule(new JavaTimeModule()), 10);
        EscrowService escrowService = new EscrowService(accountRepository, ledgerRepository,
                callbackRepository, outboxPublisher,
                new TransactionTemplate(new DataSourceTransactionManager(jdbcTemplate.getDataSource())));
        trialRefundService = new TrialRefundService(refundRepository);

        ObjectMapper objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        EscrowCallbackService callbackService = new EscrowCallbackService(
                objectMapper, callbackRepository, escrowService,
                new com.dianshi.settlement.refund.RefundCallbackService(
                        refundRepository, callbackRepository, outboxPublisher));
        EscrowCallbackController controller = new EscrowCallbackController(
                new EscrowSignatureVerifier(SettlementTestSupport.CALLBACK_SECRET), callbackService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @BeforeEach
    void cleanTables() {
        SettlementTestSupport.cleanFundsTables(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM outbox_message");
    }

    // ---------------------------------------------------------------- 401（验签）

    @Test
    void missingOrInvalidSignatureIsRejectedWith401AndNothingRecorded() throws Exception {
        String body = depositBody("TXN-SIG-1", "ORD-SIG-1", 10000, "SUCCESS");

        // 缺失签名头
        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body))
                .andExpect(status().isUnauthorized());
        // 格式错误（无 t/n）
        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", "v1=deadbeef"))
                .andExpect(status().isUnauthorized());
        // 签名值被篡改（HMAC 不匹配）
        String tampered = freshSignature(body).replaceFirst("v1=[0-9a-f]{4}", "v1=0000");
        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", tampered))
                .andExpect(status().isUnauthorized());

        assertThat(callbackCount("TXN-SIG-1")).as("验签失败不得落任何回调原文").isZero();
        assertThat(ledgerCount("ORD-SIG-1")).isZero();
    }

    @Test
    void staleTimestampBeyondFiveMinutesIsRejectedWith401() throws Exception {
        String body = depositBody("TXN-STALE-1", "ORD-STALE-1", 10000, "SUCCESS");
        long staleTimestamp = Instant.now().getEpochSecond() - 301;

        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature",
                                SettlementTestSupport.signature(staleTimestamp, "nonce-stale-1", body)))
                .andExpect(status().isUnauthorized());

        // 容差边界内（300s）签名可通过验签：未建账只登记 FAILED，不再 401
        long freshTimestamp = Instant.now().getEpochSecond() - 300;
        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature",
                                SettlementTestSupport.signature(freshTimestamp, "nonce-stale-2", body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true));
        assertThat(processStatus("TXN-STALE-1", "DEPOSIT")).isEqualTo("FAILED");
    }

    @Test
    void replayedNonceIsRejectedWith401() throws Exception {
        String body = depositBody("TXN-NONCE-1", "ORD-NONCE-1", 5000, "SUCCESS");
        String signature = freshSignature(body);

        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", signature))
                .andExpect(status().isOk());
        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", signature))
                .andExpect(status().isUnauthorized());
    }

    // ---------------------------------------------------------------- 幂等重推

    @Test
    void duplicatePushReturnsDuplicateTrueAndDoesNotBookTwice() throws Exception {
        accountRepository.insertReturningId("ORD-DUP-1", 20000);
        String body = depositBody("TXN-DUP-1", "ORD-DUP-1", 20000, "SUCCESS");

        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true))
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.escrowTxnNo").value("TXN-DUP-1"));

        // 同 escrowTxnNo 重推（换 nonce/时间戳重签，签名仍合法）
        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true))
                .andExpect(jsonPath("$.duplicate").value(true));

        assertThat(ledgerCount("ORD-DUP-1")).as("重复推送不得重复记账").isEqualTo(1);
        EscrowAccount account = accountRepository.findByOrderNo("ORD-DUP-1").orElseThrow();
        assertThat(account.balance()).as("余额不随重推变化").isEqualTo(20000);
        assertThat(callbackRepository.findByTxnNoAndEventType("TXN-DUP-1", "DEPOSIT").orElseThrow().processStatus())
                .isEqualTo("APPLIED");
    }

    // ---------------------------------------------------------------- 金额一致性（T099 验收）

    @Test
    void depositAmountMismatchingExpectedTotalIsRegisteredFailedWithoutBooking() throws Exception {
        accountRepository.insertReturningId("ORD-AMT-1", 10000);
        String body = depositBody("TXN-AMT-1", "ORD-AMT-1", 9999, "SUCCESS");

        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true))
                .andExpect(jsonPath("$.duplicate").value(false));

        assertThat(processStatus("TXN-AMT-1", "DEPOSIT")).as("金额不一致登记 FAILED").isEqualTo("FAILED");
        assertThat(ledgerCount("ORD-AMT-1")).as("金额不一致不入台账").isZero();
        assertThat(accountRepository.findByOrderNo("ORD-AMT-1").orElseThrow().balance())
                .as("金额不一致不动余额").isZero();
    }

    @Test
    void depositForUnopenedAccountIsRegisteredFailed() throws Exception {
        String body = depositBody("TXN-NOACC-1", "ORD-NOACC-1", 5000, "SUCCESS");

        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk());

        assertThat(processStatus("TXN-NOACC-1", "DEPOSIT")).as("订单未建账登记 FAILED").isEqualTo("FAILED");
        assertThat(ledgerCount("ORD-NOACC-1")).isZero();
    }

    @Test
    void depositFailedResultIsRegisteredFailedWithoutBooking() throws Exception {
        accountRepository.insertReturningId("ORD-FAIL-1", 5000);
        String body = depositBody("TXN-FAIL-1", "ORD-FAIL-1", 5000, "FAILED");

        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk());

        assertThat(processStatus("TXN-FAIL-1", "DEPOSIT")).isEqualTo("FAILED");
        assertThat(ledgerCount("ORD-FAIL-1")).isZero();
        assertThat(accountRepository.findByOrderNo("ORD-FAIL-1").orElseThrow().balance()).isZero();
    }

    // ---------------------------------------------------------------- 建账 + 正确回调（T048/T099 主链路）

    @Test
    void correctDepositAfterOpenEscrowAccountBooksLedgerAccountAndOutboxEvent() throws Exception {
        long accountId = accountRepository.insertReturningId("ORD-OK-1", 25000);
        assertThat(accountId).isPositive();
        String body = depositBody("TXN-OK-1", "ORD-OK-1", 25000, "SUCCESS");

        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.received").value(true))
                .andExpect(jsonPath("$.duplicate").value(false));

        List<LedgerEntry> ledger = ledgerRepository.findByOrderNo("ORD-OK-1");
        assertThat(ledger).as("台账恰好 1 行").hasSize(1);
        LedgerEntry entry = ledger.get(0);
        assertThat(entry.entryType()).isEqualTo("ESCROW_IN");
        assertThat(entry.party()).isEqualTo("ESCROW");
        assertThat(entry.direction()).isEqualTo(1);
        assertThat(entry.amount()).isEqualTo(25000);
        assertThat(entry.externalTxnNo()).isEqualTo("TXN-OK-1");
        assertThat(entry.idemKey()).isEqualTo("TXN-OK-1:DEPOSIT");

        EscrowAccount account = accountRepository.findByOrderNo("ORD-OK-1").orElseThrow();
        assertThat(account.balance()).isEqualTo(25000);
        assertThat(account.totalIn()).isEqualTo(25000);
        assertThat(account.totalSettled()).isZero();

        List<OutboxMessage> events = jdbcTemplate.query(
                "SELECT id, event_type, aggregate_no, payload, status, retry_count FROM outbox_message "
                        + "WHERE event_type = 'SETTLE_ESCROW_DEPOSITED'",
                (rs, rowNum) -> new OutboxMessage(rs.getLong("id"), rs.getString("event_type"),
                        rs.getString("aggregate_no"), rs.getString("payload"), rs.getString("status"),
                        rs.getInt("retry_count"), null));
        assertThat(events).as("outbox 收到 SETTLE_ESCROW_DEPOSITED").hasSize(1);
        OutboxMessage event = events.get(0);
        assertThat(event.aggregateNo()).isEqualTo("ORD-OK-1");
        assertThat(event.status()).isEqualTo("PENDING");
        assertThat(event.payload())
                .contains("SETTLE_ESCROW_DEPOSITED").contains("TXN-OK-1").contains("25000");
        assertThat(processStatus("TXN-OK-1", "DEPOSIT")).isEqualTo("APPLIED");
    }

    // ---------------------------------------------------------------- GET /transactions

    @Test
    void transactionLookupMapsCallbackRowAndReturns404ForUnknown() throws Exception {
        accountRepository.insertReturningId("ORD-GET-1", 30000);
        String body = depositBody("TXN-GET-1", "ORD-GET-1", 30000, "SUCCESS");
        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/internal/escrow/transactions/TXN-GET-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.escrowTxnNo").value("TXN-GET-1"))
                .andExpect(jsonPath("$.orderNo").value("ORD-GET-1"))
                .andExpect(jsonPath("$.eventType").value("DEPOSIT"))
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.amountCents").value(30000))
                .andExpect(jsonPath("$.occurredAt").isNotEmpty());

        mockMvc.perform(get("/internal/escrow/transactions/TXN-MISSING"))
                .andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- refund-callback（T049 异步闭环）

    @Test
    void refundSuccessCallbackCompletesRefundAndPublishesRefundCompleted() throws Exception {
        TrialRefundService.RefundTicket ticket =
                trialRefundService.applyTrialRefund("TR-REFUND-OK-1", 8800, "TRIAL_UNSATISFIED");
        assertThat(ticket.status()).isEqualTo("PROCESSING");

        String body = refundBody("TXN-REFUND-1", "TR-REFUND-OK-1", 8800, "SUCCESS");
        mockMvc.perform(post(REFUND_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(false));

        Map<String, Object> refund = jdbcTemplate.queryForMap(
                "SELECT status, external_refund_no, fail_code FROM refund_record WHERE trial_no = ?",
                "TR-REFUND-OK-1");
        assertThat(refund.get("status")).isEqualTo("DONE");
        assertThat(refund.get("external_refund_no")).isEqualTo("TXN-REFUND-1");

        String payload = jdbcTemplate.queryForObject(
                "SELECT payload FROM outbox_message WHERE event_type = 'REFUND_COMPLETED'", String.class);
        assertThat(payload)
                .as("outbox 发布 REFUND_COMPLETED 且携带 refundNo/orderNo/trialNo/amountCents")
                .contains("REFUND_COMPLETED").contains(ticket.refundNo())
                .contains("TR-REFUND-OK-1").contains("8800");
        assertThat(processStatus("TXN-REFUND-1", "REFUND")).isEqualTo("APPLIED");
    }

    @Test
    void duplicateRefundCallbackOnlyTakesEffectOnce() throws Exception {
        trialRefundService.applyTrialRefund("TR-REFUND-DUP-1", 5000, "TRIAL_UNSATISFIED");
        String body = refundBody("TXN-REFUND-DUP-1", "TR-REFUND-DUP-1", 5000, "SUCCESS");

        mockMvc.perform(post(REFUND_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(false));
        mockMvc.perform(post(REFUND_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));

        assertThat(jdbcTemplate.queryForObject(
                "SELECT status FROM refund_record WHERE trial_no = 'TR-REFUND-DUP-1'", String.class))
                .isEqualTo("DONE");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_message WHERE event_type = 'REFUND_COMPLETED'", Integer.class))
                .as("同一 escrowTxnNo 重复回调只生效一次").isEqualTo(1);
    }

    @Test
    void refundAmountMismatchMarksRefundAndCallbackFailed() throws Exception {
        trialRefundService.applyTrialRefund("TR-REFUND-BAD-1", 5000, "TRIAL_UNSATISFIED");
        String body = refundBody("TXN-REFUND-2", "TR-REFUND-BAD-1", 4999, "SUCCESS");

        mockMvc.perform(post(REFUND_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk());

        Map<String, Object> refund = jdbcTemplate.queryForMap(
                "SELECT status, fail_code FROM refund_record WHERE trial_no = ?", "TR-REFUND-BAD-1");
        assertThat(refund.get("status")).isEqualTo("FAILED");
        assertThat(refund.get("fail_code")).isEqualTo("AMOUNT_MISMATCH");
        assertThat(processStatus("TXN-REFUND-2", "REFUND")).isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_message WHERE event_type = 'REFUND_COMPLETED'", Integer.class))
                .isZero();
    }

    @Test
    void refundFailedCallbackMarksRefundFailedAndSchedulesRetry() throws Exception {
        trialRefundService.applyTrialRefund("TR-REFUND-FAIL-1", 6000, "TRIAL_UNSATISFIED");
        String body = refundBody("TXN-REFUND-3", "TR-REFUND-FAIL-1", 6000, "FAILED");

        mockMvc.perform(post(REFUND_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isOk());

        assertThat(processStatus("TXN-REFUND-3", "REFUND")).isEqualTo("FAILED");
        Map<String, Object> refund = jdbcTemplate.queryForMap(
                "SELECT status, fail_code, next_retry_at, manual_required FROM refund_record WHERE trial_no = ?",
                "TR-REFUND-FAIL-1");
        assertThat(refund.get("status")).as("T100：FAILED 回调直接置退款单 FAILED").isEqualTo("FAILED");
        assertThat(refund.get("fail_code")).as("FAILED 必须写 fail_code").isNotNull();
        assertThat(refund.get("next_retry_at")).as("FAILED 必须写 next_retry_at 进入自动重试").isNotNull();
        assertThat(refund.get("manual_required")).isEqualTo(false);

        String failedPayload = jdbcTemplate.queryForObject(
                "SELECT payload FROM outbox_message WHERE event_type = 'REFUND_FAILED'", String.class);
        assertThat(failedPayload)
                .as("T061：退款失败发布 RefundFailed，booking 保持 REFUNDING 并记录原因")
                .contains("INSUFFICIENT_BALANCE").contains("TR-REFUND-FAIL-1");
    }

    // ---------------------------------------------------------------- 400（契约校验）

    @Test
    void eventTypeMismatchingPathOrMalformedBodyIsRejectedWith400() throws Exception {
        String body = refundBody("TXN-PATH-1", "ORD-PATH-1", 5000, "SUCCESS");
        // REFUND 事件打到 deposit 路径必须 400
        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content(body)
                        .header("X-Escrow-Signature", freshSignature(body)))
                .andExpect(status().isBadRequest());
        // 非法 JSON 必须 400
        mockMvc.perform(post(DEPOSIT_URL).contentType("application/json").content("{not-json")
                        .header("X-Escrow-Signature", freshSignature("{not-json")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void balanceCheckConstraintBlocksTamperedAccountUpdate() {
        accountRepository.insertReturningId("ORD-CHK-CB-1", 1000);
        long id = jdbcTemplate.queryForObject(
                "SELECT id FROM escrow_account WHERE order_no = 'ORD-CHK-CB-1'", Long.class);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE escrow_account SET balance = balance + 500 WHERE id = ?", id))
                .as("破坏 balance = total_in - settled - refunded 的 UPDATE 必须被 CHECK 拒绝")
                .isInstanceOf(DataAccessException.class);
        assertThat(accountRepository.findByOrderNo("ORD-CHK-CB-1").orElseThrow().balance()).isZero();
    }

    // ---------------------------------------------------------------- fixtures & helpers

    private static void createOutboxTable(JdbcTemplate jdbcTemplate) {
        // 与 domain V3__outbox.sql 一致：settlement 事务内发布事件需要 outbox_message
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

    private static String depositBody(String escrowTxnNo, String orderNo, long amountCents, String status) {
        return ("{\"escrowTxnNo\":\"" + escrowTxnNo + "\",\"orderNo\":\"" + orderNo
                + "\",\"eventType\":\"DEPOSIT\",\"status\":\"" + status
                + "\",\"amountCents\":" + amountCents
                + ",\"currency\":\"CNY\",\"occurredAt\":\"2026-12-02T09:00:00Z\"}");
    }

    private static String refundBody(String escrowTxnNo, String referenceNo, long amountCents, String status) {
        String failureCode = "FAILED".equals(status)
                ? ",\"failureCode\":\"INSUFFICIENT_BALANCE\",\"failureMessage\":\"余额不足\""
                : "";
        return ("{\"escrowTxnNo\":\"" + escrowTxnNo + "\",\"orderNo\":\"" + referenceNo
                + "\",\"eventType\":\"REFUND\",\"status\":\"" + status
                + "\",\"amountCents\":" + amountCents
                + ",\"currency\":\"CNY\",\"occurredAt\":\"2026-12-02T09:30:00Z\"" + failureCode + "}");
    }

    private static String freshSignature(String body) {
        return SettlementTestSupport.signature(
                Instant.now().getEpochSecond(),
                "nonce-" + UUID.randomUUID(),
                body);
    }

    private static int callbackCount(String escrowTxnNo) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM escrow_callback WHERE escrow_txn_no = ?", Integer.class, escrowTxnNo);
    }

    private static String processStatus(String escrowTxnNo, String eventType) {
        return jdbcTemplate.queryForObject(
                "SELECT process_status FROM escrow_callback WHERE escrow_txn_no = ? AND event_type = ?",
                String.class, escrowTxnNo, eventType);
    }

    private static int ledgerCount(String orderNo) {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM settlement_ledger WHERE order_no = ?", Integer.class, orderNo);
    }
}
