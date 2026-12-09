package com.dianshi.identity.auth;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * account_phone 表 JDBC 仓储（T012，ds_domain）。
 * 手机号→账号不可逆解析：uk_phone_hash 保证一手机号一账号映射。
 */
@Repository
public class AccountPhoneRepository {

    private static final RowMapper<AccountPhoneRecord> ROW_MAPPER = (rs, rowNum) -> new AccountPhoneRecord(
            rs.getLong("id"),
            rs.getLong("account_id"),
            rs.getString("phone_hash"),
            rs.getString("phone_ref"),
            rs.getString("source"),
            toInstant(rs.getObject("created_at", LocalDateTime.class)));

    private final JdbcTemplate jdbcTemplate;

    public AccountPhoneRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 按手机号哈希查询。 */
    public Optional<AccountPhoneRecord> findByPhoneHash(String phoneHash) {
        return jdbcTemplate.query("""
                SELECT id, account_id, phone_hash, phone_ref, source, created_at
                FROM account_phone WHERE phone_hash = ?
                """, ROW_MAPPER, phoneHash).stream().findFirst();
    }

    /** 按账号查询。 */
    public List<AccountPhoneRecord> findByAccountId(long accountId) {
        return jdbcTemplate.query("""
                SELECT id, account_id, phone_hash, phone_ref, source, created_at
                FROM account_phone WHERE account_id = ?
                """, ROW_MAPPER, accountId);
    }

    /**
     * upsert：phone_hash 已存在则更新归属（同账号幂等成功、跨账号返回既有供冲突判定）。
     *
     * @return true = 本次写入/属主即入参账号；false = 该手机号已归属其它账号
     */
    public boolean upsert(AccountPhoneRecord record) {
        Optional<AccountPhoneRecord> existing = findByPhoneHash(record.phoneHash());
        if (existing.isPresent()) {
            return existing.get().accountId() == record.accountId();
        }
        LocalDateTime utc = LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC);
        try {
            jdbcTemplate.update("""
                    INSERT INTO account_phone (account_id, phone_hash, phone_ref, source, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, record.accountId(), record.phoneHash(), record.phoneRef(), record.source(), utc, utc);
            return true;
        } catch (DuplicateKeyException ex) {
            // 并发写入：重读判定归属
            return findByPhoneHash(record.phoneHash())
                    .map(r -> r.accountId() == record.accountId())
                    .orElse(false);
        }
    }

    private static Instant toInstant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }

    /** account_phone 行记录。 */
    public record AccountPhoneRecord(long id, long accountId, String phoneHash,
                                     String phoneRef, String source, Instant createdAt) {
        public AccountPhoneRecord(long accountId, String phoneHash, String phoneRef, String source) {
            this(0L, accountId, phoneHash, phoneRef, source, null);
        }
    }
}
