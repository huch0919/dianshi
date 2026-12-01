package com.dianshi.identity.auth;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * account 表 JDBC 仓储（M1 dev：免密登录，password_hash 允许为空）。
 */
@Repository
public class AccountRepository {

    private static final String INSERT_SQL = """
            INSERT INTO account (account_no, username, password_hash, role, status, created_at, updated_at, version)
            VALUES (?, ?, ?, ?, ?, ?, ?, 0)
            """;
    private static final String SELECT_BY_USERNAME_SQL = """
            SELECT id, account_no, username, password_hash, role, status, created_at, updated_at, version
            FROM account WHERE username = ?
            """;
    private static final String SELECT_BY_ID_SQL = """
            SELECT id, account_no, username, password_hash, role, status, created_at, updated_at, version
            FROM account WHERE id = ?
            """;

    private static final RowMapper<Account> ROW_MAPPER = (rs, rowNum) -> new Account(
            rs.getLong("id"),
            rs.getString("account_no"),
            rs.getString("username"),
            rs.getString("password_hash"),
            Role.valueOf(rs.getString("role")),
            rs.getString("status"),
            toInstant(rs.getTimestamp("created_at")),
            toInstant(rs.getTimestamp("updated_at")),
            rs.getLong("version"));

    private final JdbcTemplate jdbcTemplate;

    public AccountRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long insert(Account account) {
        Instant now = Instant.now();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            var ps = connection.prepareStatement(INSERT_SQL, new String[]{"id"});
            ps.setString(1, account.accountNo());
            ps.setString(2, account.username());
            ps.setString(3, account.passwordHash());
            ps.setString(4, account.role().name());
            ps.setString(5, account.status());
            ps.setTimestamp(6, Timestamp.from(account.createdAt() != null ? account.createdAt() : now));
            ps.setTimestamp(7, Timestamp.from(account.updatedAt() != null ? account.updatedAt() : now));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? 0L : key.longValue();
    }

    public Optional<Account> findByUsername(String username) {
        List<Account> accounts = jdbcTemplate.query(SELECT_BY_USERNAME_SQL, ROW_MAPPER, username);
        return accounts.stream().findFirst();
    }

    public Optional<Account> findByAccountId(long accountId) {
        List<Account> accounts = jdbcTemplate.query(SELECT_BY_ID_SQL, ROW_MAPPER, accountId);
        return accounts.stream().findFirst();
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
