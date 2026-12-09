package com.dianshi.identity.wechat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * wechat_binding 表 JDBC 仓储（T008，ds_domain）。
 * 风格对齐同模块 auth/AccountRepository：JdbcTemplate + RowMapper，UTC 字面量写 DATETIME(3)。
 * 解绑/换绑保留历史（status=UNBOUND + unbound_at），禁止物理删除。
 */
@Repository
public class WechatBindingRepository {

    private static final String COLUMNS = """
            id, binding_no, openid, unionid, account_id, role, phone_ref, phone_hash,
            status, bound_at, unbound_at, created_at, updated_at, version
            """;

    private static final RowMapper<WechatBindingRecord> ROW_MAPPER = (rs, rowNum) -> new WechatBindingRecord(
            rs.getLong("id"),
            rs.getString("binding_no"),
            rs.getString("openid"),
            rs.getString("unionid"),
            rs.getLong("account_id"),
            rs.getString("role"),
            rs.getString("phone_ref"),
            rs.getString("phone_hash"),
            rs.getString("status"),
            toInstant(rs.getObject("bound_at", LocalDateTime.class)),
            toInstant(rs.getObject("unbound_at", LocalDateTime.class)),
            toInstant(rs.getObject("created_at", LocalDateTime.class)),
            toInstant(rs.getObject("updated_at", LocalDateTime.class)),
            rs.getLong("version"));

    private final JdbcTemplate jdbcTemplate;

    public WechatBindingRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 按 openid 查询 ACTIVE 绑定（uk_openid 全局唯一，ACTIVE/UNBOUND 由 status 区分）。 */
    public Optional<WechatBindingRecord> findActiveByOpenid(String openid) {
        return jdbcTemplate.query("SELECT " + COLUMNS + """
                FROM wechat_binding WHERE openid = ? AND status = 'ACTIVE'
                """, ROW_MAPPER, openid).stream().findFirst();
    }

    /** 按 openid 查询最新一条记录（含 UNBOUND，二次放号校验用）。 */
    public Optional<WechatBindingRecord> findLatestByOpenid(String openid) {
        return jdbcTemplate.query("SELECT " + COLUMNS + """
                FROM wechat_binding WHERE openid = ? ORDER BY id DESC LIMIT 1
                """, ROW_MAPPER, openid).stream().findFirst();
    }

    /** 按账号查询 ACTIVE 绑定（一账号仅一条，由业务保证）。 */
    public Optional<WechatBindingRecord> findActiveByAccountId(long accountId) {
        return jdbcTemplate.query("SELECT " + COLUMNS + """
                FROM wechat_binding WHERE account_id = ? AND status = 'ACTIVE'
                """, ROW_MAPPER, accountId).stream().findFirst();
    }

    /** 按手机号哈希查询 ACTIVE 绑定。 */
    public List<WechatBindingRecord> findActiveByPhoneHash(String phoneHash) {
        return jdbcTemplate.query("SELECT " + COLUMNS + """
                FROM wechat_binding WHERE phone_hash = ? AND status = 'ACTIVE'
                """, ROW_MAPPER, phoneHash);
    }

    /** 插入绑定记录，返回自增主键。 */
    public long insert(WechatBindingRecord record) {
        Instant now = Instant.now();
        LocalDateTime utc = LocalDateTime.ofInstant(now, ZoneOffset.UTC);
        org.springframework.jdbc.support.KeyHolder keyHolder =
                new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            var ps = connection.prepareStatement("""
                    INSERT INTO wechat_binding
                    (binding_no, openid, unionid, account_id, role, phone_ref, phone_hash,
                     status, bound_at, unbound_at, created_at, updated_at, version)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, 0)
                    """, new String[]{"id"});
            ps.setString(1, record.bindingNo());
            ps.setString(2, record.openid());
            ps.setString(3, record.unionid());
            ps.setLong(4, record.accountId());
            ps.setString(5, record.role());
            ps.setString(6, record.phoneRef());
            ps.setString(7, record.phoneHash());
            ps.setString(8, record.status() == null ? WechatBindingRecord.STATUS_ACTIVE : record.status());
            ps.setObject(9, record.boundAt() == null
                    ? utc : LocalDateTime.ofInstant(record.boundAt(), ZoneOffset.UTC));
            ps.setObject(10, utc);
            ps.setObject(11, utc);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? 0L : key.longValue();
    }

    /** 解绑：ACTIVE → UNBOUND（保留历史，禁止删除）。@return 更新行数（0 表示已非 ACTIVE） */
    public int markUnbound(long bindingId) {
        LocalDateTime utc = LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC);
        return jdbcTemplate.update("""
                UPDATE wechat_binding
                SET status = 'UNBOUND', unbound_at = ?, updated_at = ?, version = version + 1
                WHERE id = ? AND status = 'ACTIVE'
                """, utc, utc, bindingId);
    }

    private static Instant toInstant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }
}
