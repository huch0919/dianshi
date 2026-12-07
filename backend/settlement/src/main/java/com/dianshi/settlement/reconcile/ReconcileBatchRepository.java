package com.dianshi.settlement.reconcile;

import java.time.LocalDate;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * reconcile_batch JDBC 仓储（T060，data-model §12）。
 * 同一业务日只保留一条批次（uk_biz_date），重复执行以最新结果覆盖。
 */
@Repository
public class ReconcileBatchRepository {

    private static final String UPSERT_SQL = """
            INSERT INTO reconcile_batch (batch_no, biz_date, expected_amount, actual_amount, diff_amount, status, detail)
            VALUES (?, ?, ?, ?, ?, ?, CAST(? AS JSON))
            ON DUPLICATE KEY UPDATE
                batch_no = VALUES(batch_no),
                expected_amount = VALUES(expected_amount),
                actual_amount = VALUES(actual_amount),
                diff_amount = VALUES(diff_amount),
                status = VALUES(status),
                detail = VALUES(detail)
            """;
    private static final String SUM_LEDGER_IN_SQL =
            "SELECT COALESCE(SUM(amount), 0) FROM settlement_ledger WHERE entry_type = 'ESCROW_IN'";
    private static final String SUM_LEDGER_OUT_SQL = """
            SELECT COALESCE(SUM(amount), 0) FROM settlement_ledger
            WHERE entry_type IN ('LESSON_SETTLE', 'PLATFORM_FEE', 'REFUND_OUT')
            """;
    private static final String SUM_ACCOUNT_IN_SQL =
            "SELECT COALESCE(SUM(total_in), 0) FROM escrow_account";
    private static final String SUM_ACCOUNT_OUT_SQL =
            "SELECT COALESCE(SUM(total_settled + total_refunded), 0) FROM escrow_account";
    private static final String DIFF_EXISTS_SQL =
            "SELECT COUNT(*) FROM reconcile_batch WHERE biz_date = ? AND status = 'DIFF'";

    private final JdbcTemplate jdbcTemplate;

    public ReconcileBatchRepository(@Qualifier("settlementJdbcTemplate") JdbcTemplate settlementJdbcTemplate) {
        this.jdbcTemplate = settlementJdbcTemplate;
    }

    public long sumLedgerIn() {
        return jdbcTemplate.queryForObject(SUM_LEDGER_IN_SQL, Long.class);
    }

    public long sumLedgerOut() {
        return jdbcTemplate.queryForObject(SUM_LEDGER_OUT_SQL, Long.class);
    }

    public long sumAccountIn() {
        return jdbcTemplate.queryForObject(SUM_ACCOUNT_IN_SQL, Long.class);
    }

    public long sumAccountOut() {
        return jdbcTemplate.queryForObject(SUM_ACCOUNT_OUT_SQL, Long.class);
    }

    public void upsert(String batchNo, LocalDate bizDate, long expected, long actual, long diff,
                       String status, String detailJson) {
        jdbcTemplate.update(UPSERT_SQL, batchNo, java.sql.Date.valueOf(bizDate),
                expected, actual, diff, status, detailJson);
    }

    /** 指定业务日是否存在未消除的差异（阻断当日新结算）。 */
    public boolean hasDiff(LocalDate bizDate) {
        Integer count = jdbcTemplate.queryForObject(DIFF_EXISTS_SQL, Integer.class,
                java.sql.Date.valueOf(bizDate));
        return count != null && count > 0;
    }
}
