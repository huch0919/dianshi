package com.dianshi.settlement.escrow;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * escrow_callback JDBC 仓储（data-model §12）。
 * 幂等由 uk_escrow_txn (escrow_txn_no, event_type) 承担：重复推送只落一条，不重复记账。
 */
@Repository
public class EscrowCallbackRepository {

    private static final String INSERT_SQL = """
            INSERT INTO escrow_callback (escrow_txn_no, order_no, event_type, status, amount_cents,
                                         currency, occurred_at, payload, payload_digest, signature_ok,
                                         process_status, received_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_BY_TXN_NO_AND_EVENT_SQL = """
            SELECT id, escrow_txn_no, order_no, event_type, status, amount_cents, currency, occurred_at,
                   payload, payload_digest, signature_ok, process_status, received_at
            FROM escrow_callback
            WHERE escrow_txn_no = ? AND event_type = ?
            """;
    private static final String SELECT_BY_TXN_NO_SQL = """
            SELECT id, escrow_txn_no, order_no, event_type, status, amount_cents, currency, occurred_at,
                   payload, payload_digest, signature_ok, process_status, received_at
            FROM escrow_callback
            WHERE escrow_txn_no = ?
            ORDER BY received_at DESC, id DESC
            LIMIT 1
            """;
    private static final String MARK_PROCESS_STATUS_SQL = """
            UPDATE escrow_callback SET process_status = ?
            WHERE escrow_txn_no = ? AND event_type = ?
            """;

    private static final RowMapper<EscrowCallbackRecord> ROW_MAPPER = (rs, rowNum) -> new EscrowCallbackRecord(
            rs.getLong("id"),
            rs.getString("escrow_txn_no"),
            rs.getString("order_no"),
            rs.getString("event_type"),
            rs.getString("status"),
            rs.getLong("amount_cents"),
            rs.getString("currency"),
            toInstant(rs.getTimestamp("occurred_at")),
            rs.getString("payload"),
            rs.getString("payload_digest"),
            rs.getBoolean("signature_ok"),
            rs.getString("process_status"),
            toInstant(rs.getTimestamp("received_at")));

    private final JdbcTemplate jdbcTemplate;

    public EscrowCallbackRepository(@Qualifier("settlementJdbcTemplate") JdbcTemplate settlementJdbcTemplate) {
        this.jdbcTemplate = settlementJdbcTemplate;
    }

    /**
     * 落回调原文（process_status=RECEIVED）。
     *
     * @return true 首次落库；false uk_escrow_txn 冲突（重复推送，dup=true，不重复记账）
     */
    public boolean insertRaw(EscrowCallbackRecord record) {
        try {
            jdbcTemplate.update(INSERT_SQL,
                    record.escrowTxnNo(),
                    record.orderNo(),
                    record.eventType(),
                    record.status(),
                    record.amountCents(),
                    record.currency(),
                    Timestamp.from(record.occurredAt()),
                    record.payload(),
                    record.payloadDigest(),
                    record.signatureOk(),
                    record.processStatus(),
                    Timestamp.from(record.receivedAt()));
            return true;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }

    public Optional<EscrowCallbackRecord> findByTxnNoAndEventType(String escrowTxnNo, String eventType) {
        return jdbcTemplate.query(SELECT_BY_TXN_NO_AND_EVENT_SQL, ROW_MAPPER, escrowTxnNo, eventType)
                .stream().findFirst();
    }

    /** 按托管流水号取最近一次回调（GET /internal/escrow/transactions/{escrowTxnNo} 回读）。 */
    public Optional<EscrowCallbackRecord> findByTxnNo(String escrowTxnNo) {
        return jdbcTemplate.query(SELECT_BY_TXN_NO_SQL, ROW_MAPPER, escrowTxnNo).stream().findFirst();
    }

    public void markProcessStatus(String escrowTxnNo, String eventType, String processStatus) {
        jdbcTemplate.update(MARK_PROCESS_STATUS_SQL, processStatus, escrowTxnNo, eventType);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
