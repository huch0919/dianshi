package com.dianshi.settlement.refund;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * refund_record JDBC 仓储（data-model §12）。
 * 幂等由 uk_idem 承担：重复申请查回既有退款单，不产生第二条（T049）。
 */
@Repository
public class RefundRecordRepository {

    private static final String INSERT_SQL = """
            INSERT INTO refund_record (refund_no, order_no, trial_no, lesson_no, amount, reason_code,
                                       status, external_refund_no, idem_key, retry_count, next_retry_at,
                                       fail_code, manual_required, ops_case_no, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_COLUMNS = """
            SELECT id, refund_no, order_no, trial_no, lesson_no, amount, reason_code, status,
                   external_refund_no, idem_key, retry_count, next_retry_at, fail_code,
                   manual_required, ops_case_no, created_at
            FROM refund_record
            """;
    private static final String SELECT_BY_IDEM_KEY_SQL = SELECT_COLUMNS + " WHERE idem_key = ?";
    private static final String SELECT_BY_ORDER_OR_TRIAL_SQL = SELECT_COLUMNS
            + " WHERE order_no = ? OR trial_no = ? ORDER BY id LIMIT 1";
    private static final String SELECT_PROCESSING_BY_REFERENCE_AND_AMOUNT_SQL = SELECT_COLUMNS
            + " WHERE (order_no = ? OR trial_no = ?) AND amount = ? AND status = 'PROCESSING' ORDER BY id LIMIT 1";
    private static final String MARK_DONE_SQL = """
            UPDATE refund_record SET status = 'DONE', external_refund_no = ?, version = version + 1
            WHERE idem_key = ? AND status = 'PROCESSING'
            """;
    private static final String MARK_FAILED_SQL = """
            UPDATE refund_record SET status = 'FAILED', fail_code = ?, version = version + 1
            WHERE idem_key = ?
            """;
    private static final String MARK_FAILED_RETRY_SQL = """
            UPDATE refund_record SET status = 'FAILED', fail_code = ?, next_retry_at = ?,
                   version = version + 1
            WHERE idem_key = ? AND status <> 'DONE'
            """;
    private static final String SELECT_DUE_RETRY_SQL = SELECT_COLUMNS
            + " WHERE status = 'FAILED' AND manual_required = 0 AND next_retry_at IS NOT NULL"
            + " AND next_retry_at <= ? ORDER BY next_retry_at LIMIT ?";
    private static final String BEGIN_RETRY_SQL = """
            UPDATE refund_record SET status = 'PROCESSING', next_retry_at = NULL,
                   retry_count = retry_count + 1, version = version + 1
            WHERE id = ? AND status = 'FAILED' AND manual_required = 0
            """;
    private static final String MARK_MANUAL_SQL = """
            UPDATE refund_record SET manual_required = 1, ops_case_no = ?, version = version + 1
            WHERE id = ?
            """;

    private static final RowMapper<RefundRecord> ROW_MAPPER = (rs, rowNum) -> new RefundRecord(
            rs.getLong("id"),
            rs.getString("refund_no"),
            rs.getString("order_no"),
            rs.getString("trial_no"),
            rs.getString("lesson_no"),
            rs.getLong("amount"),
            rs.getString("reason_code"),
            rs.getString("status"),
            rs.getString("external_refund_no"),
            rs.getString("idem_key"),
            rs.getInt("retry_count"),
            toInstant(rs.getTimestamp("next_retry_at")),
            rs.getString("fail_code"),
            rs.getBoolean("manual_required"),
            rs.getString("ops_case_no"),
            toInstant(rs.getTimestamp("created_at")));

    private final JdbcTemplate jdbcTemplate;

    public RefundRecordRepository(@Qualifier("settlementJdbcTemplate") JdbcTemplate settlementJdbcTemplate) {
        this.jdbcTemplate = settlementJdbcTemplate;
    }

    /**
     * 插入退款单；uk_idem 冲突（重复申请）查回既有记录并返回既有 id，
     * 保证重复申请不产生第二条 refund_record。
     *
     * @return 退款单 id
     */
    public long insert(RefundRecord record) {
        try {
            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbcTemplate.update(con -> {
                var ps = con.prepareStatement(INSERT_SQL, new String[]{"id"});
                ps.setString(1, record.refundNo());
                ps.setString(2, record.orderNo());
                ps.setString(3, record.trialNo());
                ps.setString(4, record.lessonNo());
                ps.setLong(5, record.amount());
                ps.setString(6, record.reasonCode());
                ps.setString(7, record.status());
                ps.setString(8, record.externalRefundNo());
                ps.setString(9, record.idemKey());
                ps.setInt(10, record.retryCount());
                setNullableTimestamp(ps, 11, record.nextRetryAt());
                ps.setString(12, record.failCode());
                ps.setBoolean(13, record.manualRequired());
                ps.setString(14, record.opsCaseNo());
                ps.setTimestamp(15, Timestamp.from(
                        record.createdAt() != null ? record.createdAt() : Instant.now()));
                return ps;
            }, keyHolder);
            Number key = keyHolder.getKey();
            return key == null ? findIdByIdemKey(record.idemKey()) : key.longValue();
        } catch (DuplicateKeyException ex) {
            return findIdByIdemKey(record.idemKey());
        }
    }

    public Optional<RefundRecord> findByIdemKey(String idemKey) {
        return jdbcTemplate.query(SELECT_BY_IDEM_KEY_SQL, ROW_MAPPER, idemKey).stream().findFirst();
    }

    /**
     * 幂等回查：按订单号或试课号匹配退款单（回调登记时用于定位既有退款单）。
     * 试课退款无订单，托管方回执的引用可能落在 trial_no 上；null 参数经 SQL「= NULL」恒不匹配。
     */
    public Optional<RefundRecord> findByIdempotentLookup(String orderNo, String trialNo) {
        return jdbcTemplate.query(SELECT_BY_ORDER_OR_TRIAL_SQL, ROW_MAPPER, orderNo, trialNo)
                .stream().findFirst();
    }

    /** 按（订单/试课引用 + 金额）匹配处理中退款单，金额不一致视为无匹配。 */
    public Optional<RefundRecord> findByOrderNoAndAmountProcessing(String referenceNo, long amountCents) {
        return jdbcTemplate.query(SELECT_PROCESSING_BY_REFERENCE_AND_AMOUNT_SQL, ROW_MAPPER,
                referenceNo, referenceNo, amountCents).stream().findFirst();
    }

    /** 登记退款成功：PROCESSING → DONE 并记录托管方流水。@return 受影响行数（0 = 已终态，幂等跳过） */
    public int markDone(String idemKey, String externalRefundNo) {
        return jdbcTemplate.update(MARK_DONE_SQL, externalRefundNo, idemKey);
    }

    /** 登记退款失败：置 FAILED 与失败原因码（data-model：FAILED 必须写 fail_code）。 */
    public int markFailed(String idemKey, String failCode) {
        return jdbcTemplate.update(MARK_FAILED_SQL, failCode, idemKey);
    }

    /** 登记退款失败并安排自动重试时间（T112：FAILED 必须写 fail_code 与 next_retry_at）。 */
    public int markFailedWithRetry(String idemKey, String failCode, Instant nextRetryAt) {
        return jdbcTemplate.update(MARK_FAILED_RETRY_SQL, failCode, Timestamp.from(nextRetryAt), idemKey);
    }

    /** 到期待重试的退款单（T112：按 next_retry_at 退避扫描，manual_required=0 才自动重试）。 */
    public java.util.List<RefundRecord> findDueRetries(Instant now, int limit) {
        return jdbcTemplate.query(SELECT_DUE_RETRY_SQL, ROW_MAPPER, Timestamp.from(now), limit);
    }

    /** 开始一次重试：FAILED→PROCESSING、retry_count+1、清空 next_retry_at。@return 受影响行数 */
    public int beginRetry(long id) {
        return jdbcTemplate.update(BEGIN_RETRY_SQL, id);
    }

    /** 连续失败达阈值：置 manual_required=1 并关联运营工单。 */
    public int markManual(long id, String opsCaseNo) {
        return jdbcTemplate.update(MARK_MANUAL_SQL, opsCaseNo, id);
    }

    private long findIdByIdemKey(String idemKey) {
        return jdbcTemplate.queryForObject(
                "SELECT id FROM refund_record WHERE idem_key = ?", Long.class, idemKey);
    }

    private static void setNullableTimestamp(java.sql.PreparedStatement ps, int index, Instant instant)
            throws java.sql.SQLException {
        if (instant == null) {
            ps.setNull(index, java.sql.Types.TIMESTAMP);
        } else {
            ps.setTimestamp(index, Timestamp.from(instant));
        }
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
