package com.dianshi.settlement.refund;

import java.util.Map;

import com.dianshi.settlement.SettlementTestSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T049 试课退款受理验收：受理无需任何举证材料，直接返回 PROCESSING 回执；
 * 同 trialNo 重复申请返回同一 refundNo，refund_record 仅 1 行（uk_idem 幂等）。
 */
class TrialRefundServiceTest {

    private static JdbcTemplate jdbcTemplate;
    private static RefundRecordRepository refundRepository;
    private static TrialRefundService trialRefundService;

    @BeforeAll
    static void bootstrapContainerAndWireRepositories() {
        jdbcTemplate = SettlementTestSupport.jdbcTemplate();
        SettlementTestSupport.runSettlementMigrations(jdbcTemplate);
        refundRepository = new RefundRecordRepository(jdbcTemplate);
        trialRefundService = new TrialRefundService(refundRepository);
    }

    @BeforeEach
    void cleanTables() {
        SettlementTestSupport.cleanFundsTables(jdbcTemplate);
    }

    @Test
    void acceptanceRequiresNoEvidenceAndReturnsProcessingTicket() {
        TrialRefundService.RefundTicket ticket =
                trialRefundService.applyTrialRefund("TR-T049-1", 12800, "TRIAL_UNSATISFIED");

        assertThat(ticket.refundNo()).startsWith("RF");
        assertThat(ticket.amount()).isEqualTo(12800);
        assertThat(ticket.status()).isEqualTo("PROCESSING");

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT trial_no, order_no, amount, reason_code, status, retry_count, idem_key "
                        + "FROM refund_record WHERE refund_no = ?", ticket.refundNo());
        assertThat(row.get("trial_no")).isEqualTo("TR-T049-1");
        assertThat(row.get("order_no")).as("试课退款无订单").isNull();
        assertThat(row.get("amount")).isEqualTo(12800L);
        assertThat(row.get("reason_code")).isEqualTo("TRIAL_UNSATISFIED");
        assertThat(row.get("status")).isEqualTo("PROCESSING");
        assertThat(row.get("retry_count")).isEqualTo(0);
        assertThat(row.get("idem_key")).isEqualTo("TR-T049-1:refund");
    }

    @Test
    void duplicateTrialRefundReturnsSameTicketAndSingleRecord() {
        TrialRefundService.RefundTicket first =
                trialRefundService.applyTrialRefund("TR-T049-2", 6600, "TRIAL_UNSATISFIED");
        TrialRefundService.RefundTicket second =
                trialRefundService.applyTrialRefund("TR-T049-2", 6600, "TRIAL_UNSATISFIED");

        assertThat(second.refundNo()).as("重复申请返回同一退款单号").isEqualTo(first.refundNo());
        assertThat(second.status()).isEqualTo("PROCESSING");
        assertThat(second.amount()).isEqualTo(6600);

        Integer rows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refund_record WHERE trial_no = 'TR-T049-2'", Integer.class);
        assertThat(rows).as("重复申请不产生第二条 refund_record").isEqualTo(1);
    }

    @Test
    void differentTrialsProduceIndependentRefunds() {
        TrialRefundService.RefundTicket first =
                trialRefundService.applyTrialRefund("TR-T049-3", 5000, "TRIAL_UNSATISFIED");
        TrialRefundService.RefundTicket second =
                trialRefundService.applyTrialRefund("TR-T049-4", 8000, "TRIAL_UNSATISFIED");

        assertThat(first.refundNo()).isNotEqualTo(second.refundNo());
        Integer rows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refund_record", Integer.class);
        assertThat(rows).isEqualTo(2);
    }
}
