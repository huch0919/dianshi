package com.dianshi.settlement.audit;

import java.util.Map;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.settlement.SettlementTestSupport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * T055 验收：结算、退款受理、对账差异三类资金动作均写 audit_log，
 * after 载荷含金额与外部流水号；审计写入失败不阻断资金主流程。
 */
class SettlementAuditListenerTest {

    private static JdbcTemplate jdbcTemplate;
    private static SettlementAuditListener listener;

    @BeforeAll
    static void bootstrap() {
        jdbcTemplate = SettlementTestSupport.jdbcTemplate();
        // 共享容器：先应用 db/settlement 迁移，避免后续测试类遇到非空 schema 无历史表
        SettlementTestSupport.runSettlementMigrations(jdbcTemplate);
        createAuditLogTable(jdbcTemplate);
        listener = new SettlementAuditListener(new AuditLogWriter(jdbcTemplate), new ObjectMapper());
    }

    @BeforeEach
    void cleanAuditLog() {
        jdbcTemplate.update("DELETE FROM audit_log");
    }

    @Test
    void settleRecordedWritesAmountsToAuditLog() {
        listener.settleRecorded("O-AUD-1", "L-AUD-1", 8800, 1200, 1200);

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT action, target_no, `after` FROM audit_log WHERE action = 'SETTLE_LESSON'");
        assertThat(row.get("target_no")).isEqualTo("L-AUD-1");
        assertThat(String.valueOf(row.get("after")))
                .contains("\"netAmount\": 8800")
                .contains("\"platformFee\": 1200")
                .contains("\"orderNo\": \"O-AUD-1\"");
    }

    @Test
    void refundAcceptedWritesAmountAndExternalRefundNoField() {
        listener.refundAccepted("RF-AUD-1", "O-AUD-1", 18800, "PROCESSING");

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT action, target_no, `after` FROM audit_log WHERE action = 'REFUND_ACCEPTED'");
        assertThat(row.get("target_no")).isEqualTo("RF-AUD-1");
        assertThat(String.valueOf(row.get("after")))
                .contains("\"amount\": 18800")
                .contains("\"status\": \"PROCESSING\"")
                .contains("externalRefundNo");
    }

    @Test
    void auditWriteFailureDoesNotBreakFundsFlow() {
        AuditLogWriter failing = new AuditLogWriter(jdbcTemplate) {
            @Override
            public void append(Long actorAccountId, String actorRole, String action, String targetNo,
                               String beforeJson, String afterJson, String reason) {
                throw new IllegalStateException("db down");
            }
        };
        SettlementAuditListener degraded = new SettlementAuditListener(failing, new ObjectMapper());

        assertThatCode(() -> degraded.settleRecorded("O1", "L1", 8800, 1200, 1200))
                .as("审计为旁路，写失败不得抛异常阻断结算")
                .doesNotThrowAnyException();
    }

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
