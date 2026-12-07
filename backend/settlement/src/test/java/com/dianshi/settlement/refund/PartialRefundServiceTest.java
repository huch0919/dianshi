package com.dianshi.settlement.refund;

import java.util.Map;

import com.dianshi.common.error.BusinessException;
import com.dianshi.settlement.SettlementTestSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T061 settlement 半段验收：未消课部分退款以 {@code orderNo:refund} 幂等建 refund_record（PROCESSING），
 * 金额由 booking 计算后传入；重复申请返回同一退款单；无金额可退时拒绝且不落库；不触碰订单状态。
 */
class PartialRefundServiceTest {

    private static JdbcTemplate jdbcTemplate;
    private static PartialRefundService partialRefundService;

    @BeforeAll
    static void bootstrap() {
        jdbcTemplate = SettlementTestSupport.jdbcTemplate();
        SettlementTestSupport.runSettlementMigrations(jdbcTemplate);
        partialRefundService = new PartialRefundService(new RefundRecordRepository(jdbcTemplate));
    }

    @BeforeEach
    void cleanTables() {
        SettlementTestSupport.cleanFundsTables(jdbcTemplate);
    }

    @Test
    void createsProcessingRefundWithOrderIdemKey() {
        TrialRefundService.RefundTicket ticket =
                partialRefundService.applyPartialRefund("O-T061-1", 18800, "SWITCH_TEACHER");

        assertThat(ticket.refundNo()).startsWith("RF");
        assertThat(ticket.status()).isEqualTo("PROCESSING");
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT order_no, trial_no, amount, reason_code, status, idem_key "
                        + "FROM refund_record WHERE refund_no = ?", ticket.refundNo());
        assertThat(row.get("order_no")).isEqualTo("O-T061-1");
        assertThat(row.get("trial_no")).isNull();
        assertThat(row.get("amount")).isEqualTo(18800L);
        assertThat(row.get("status")).isEqualTo("PROCESSING");
        assertThat(row.get("idem_key")).isEqualTo("O-T061-1:refund");
    }

    @Test
    void duplicateRequestReturnsSameRefundAndSingleRow() {
        TrialRefundService.RefundTicket first =
                partialRefundService.applyPartialRefund("O-T061-2", 9400, "EFFECT");
        TrialRefundService.RefundTicket second =
                partialRefundService.applyPartialRefund("O-T061-2", 9400, "EFFECT");

        assertThat(second.refundNo()).isEqualTo(first.refundNo());
        Integer rows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refund_record WHERE order_no = 'O-T061-2'", Integer.class);
        assertThat(rows).as("重复申请不产生第二条 refund_record（orderNo:refund 幂等）").isEqualTo(1);
    }

    @Test
    void rejectsNonPositiveAmountWithoutPersisting() {
        assertThatThrownBy(() -> partialRefundService.applyPartialRefund("O-T061-3", 0, "OTHER"))
                .isInstanceOf(BusinessException.class);
        Integer rows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM refund_record WHERE order_no = 'O-T061-3'", Integer.class);
        assertThat(rows).as("无可退金额时零落库").isZero();
    }
}
