package com.dianshi.settlement.escrow;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * escrow_account JDBC 仓储（ds_settlement 库，经 settlementJdbcTemplate 注入）。
 * 建账幂等由 uk_order_no 承担：冲突时查回既有账户 id（T048）。
 */
@Repository
public class EscrowAccountRepository {

    private static final String INSERT_SQL = """
            INSERT INTO escrow_account (order_no, expected_total_cents)
            VALUES (?, ?)
            """;
    private static final String SELECT_BY_ORDER_NO_SQL = """
            SELECT id, order_no, expected_total_cents, total_in, total_settled, total_refunded, balance, status
            FROM escrow_account
            WHERE order_no = ?
            """;
    private static final String APPLY_DEPOSIT_SQL = """
            UPDATE escrow_account
            SET total_in = total_in + ?, balance = balance + ?, version = version + 1
            WHERE order_no = ? AND status = 'ACTIVE' AND balance + ? >= 0
            """;

    private static final RowMapper<EscrowAccount> ROW_MAPPER = (rs, rowNum) -> new EscrowAccount(
            rs.getLong("id"),
            rs.getString("order_no"),
            rs.getLong("expected_total_cents"),
            rs.getLong("total_in"),
            rs.getLong("total_settled"),
            rs.getLong("total_refunded"),
            rs.getLong("balance"),
            rs.getString("status"));

    private final JdbcTemplate jdbcTemplate;

    public EscrowAccountRepository(@Qualifier("settlementJdbcTemplate") JdbcTemplate settlementJdbcTemplate) {
        this.jdbcTemplate = settlementJdbcTemplate;
    }

    /**
     * 幂等建账：插入新账户；uk_order_no 冲突（并发重复建账）查回既有 id，返回既有账户。
     *
     * @return 托管账户 id
     */
    public long insertReturningId(String orderNo, long expectedTotalCents) {
        try {
            KeyHolder keyHolder = new GeneratedKeyHolder();
            jdbcTemplate.update(con -> {
                var ps = con.prepareStatement(INSERT_SQL, new String[]{"id"});
                ps.setString(1, orderNo);
                ps.setLong(2, expectedTotalCents);
                return ps;
            }, keyHolder);
            Number key = keyHolder.getKey();
            return key == null ? findIdByOrderNo(orderNo) : key.longValue();
        } catch (DuplicateKeyException ex) {
            return findIdByOrderNo(orderNo);
        }
    }

    public Optional<EscrowAccount> findByOrderNo(String orderNo) {
        return jdbcTemplate.query(SELECT_BY_ORDER_NO_SQL, ROW_MAPPER, orderNo).stream().findFirst();
    }

    /**
     * 单条 UPDATE 原子推进累计入账与余额；balance + amount 校验（WHERE + CHECK 兜底）不通过返回 0 行。
     *
     * @return 受影响行数（0 = 未建账或账户不可入账）
     */
    public int applyDeposit(String orderNo, long amountCents) {
        return jdbcTemplate.update(APPLY_DEPOSIT_SQL, amountCents, amountCents, orderNo, amountCents);
    }

    private long findIdByOrderNo(String orderNo) {
        return jdbcTemplate.queryForObject("SELECT id FROM escrow_account WHERE order_no = ?", Long.class, orderNo);
    }
}
