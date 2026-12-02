package com.dianshi.settlement.ledger;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * settlement_ledger JDBC 仓储（data-model §8）。
 * 幂等由 uk_idem 承担：重复插入直接抛 {@link DuplicateKeyException}（记账兜底，由调用方事务回滚）。
 */
@Repository
public class LedgerRepository {

    private static final String INSERT_SQL = """
            INSERT INTO settlement_ledger (ledger_no, order_no, lesson_no, entry_type, direction,
                                           amount, fee_bps, party, external_txn_no, idem_key, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_BY_IDEM_KEY_SQL = """
            SELECT ledger_no, order_no, lesson_no, entry_type, direction, amount, fee_bps,
                   party, external_txn_no, idem_key, occurred_at
            FROM settlement_ledger
            WHERE idem_key = ?
            """;
    private static final String SELECT_BY_ORDER_NO_SQL = """
            SELECT ledger_no, order_no, lesson_no, entry_type, direction, amount, fee_bps,
                   party, external_txn_no, idem_key, occurred_at
            FROM settlement_ledger
            WHERE order_no = ?
            ORDER BY occurred_at, id
            """;

    private static final RowMapper<LedgerEntry> ROW_MAPPER = (rs, rowNum) -> new LedgerEntry(
            rs.getString("ledger_no"),
            rs.getString("order_no"),
            rs.getString("lesson_no"),
            rs.getString("entry_type"),
            rs.getInt("direction"),
            rs.getLong("amount"),
            rs.getObject("fee_bps") == null ? null : rs.getInt("fee_bps"),
            rs.getString("party"),
            rs.getString("external_txn_no"),
            rs.getString("idem_key"),
            toInstant(rs.getTimestamp("occurred_at")));

    private final JdbcTemplate jdbcTemplate;

    public LedgerRepository(@Qualifier("settlementJdbcTemplate") JdbcTemplate settlementJdbcTemplate) {
        this.jdbcTemplate = settlementJdbcTemplate;
    }

    /** 插入台账；uk_idem 冲突抛 {@link DuplicateKeyException}（同幂等键重复记账被数据库拒绝）。 */
    public void insert(LedgerEntry entry) {
        jdbcTemplate.update(INSERT_SQL,
                entry.ledgerNo(),
                entry.orderNo(),
                entry.lessonNo(),
                entry.entryType(),
                entry.direction(),
                entry.amount(),
                entry.feeBps(),
                entry.party(),
                entry.externalTxnNo(),
                entry.idemKey(),
                Timestamp.from(entry.occurredAt()));
    }

    public Optional<LedgerEntry> findByIdemKey(String idemKey) {
        return jdbcTemplate.query(SELECT_BY_IDEM_KEY_SQL, ROW_MAPPER, idemKey).stream().findFirst();
    }

    public List<LedgerEntry> findByOrderNo(String orderNo) {
        return jdbcTemplate.query(SELECT_BY_ORDER_NO_SQL, ROW_MAPPER, orderNo);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
