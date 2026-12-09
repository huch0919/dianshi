package com.dianshi.ops.notify;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * 订阅票据仓储（002 移动端 T013，data-model §3）。
 *
 * <p>核销语义：{@code PENDING → SENT/FAILED} 用 {@code WHERE status='PENDING'} 条件更新，
 * 影响 0 行即表示票据已被消费或已过期，调用方必须按「不可重复下发」处理。
 * 过期票据（默认 7 天）由 {@link #expirePending(Instant)} 批量置 EXPIRED。</p>
 *
 * <p>去重：Redis {@code notify:{eventType}:{accountNo}:{bizRef}} SETNX（TTL 24h）作为前置快速去重，
 * 数据库 {@code uk_dedupe} 兜底（data-model §4）。</p>
 */
@Repository
public class SubscribeGrantRepository {

    /** 票据有效期（data-model §3「7 天，可配」）。 */
    public static final Duration DEFAULT_GRANT_TTL = Duration.ofDays(7);

    private static final Duration DEDUPE_TTL = Duration.ofHours(24);
    private static final String DEDUPE_PREFIX = "notify:";

    private static final String INSERT_SQL = """
            INSERT INTO subscribe_grant
                (grant_no, receiver_account_id, event_type, template_id, status, biz_ref,
                 sent_at, fail_reason, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, NULL, NULL, ?, ?)
            """;
    private static final String SELECT_BY_ID_SQL = """
            SELECT id, grant_no, receiver_account_id, event_type, template_id, status, biz_ref,
                   sent_at, fail_reason, created_at, updated_at
            FROM subscribe_grant
            WHERE id = ?
            """;
    private static final String SELECT_PENDING_WITH_BIZ_SQL = """
            SELECT id, grant_no, receiver_account_id, event_type, template_id, status, biz_ref,
                   sent_at, fail_reason, created_at, updated_at
            FROM subscribe_grant
            WHERE receiver_account_id = ? AND event_type = ? AND biz_ref = ? AND status = 'PENDING'
            ORDER BY id
            LIMIT 1
            """;
    private static final String SELECT_PENDING_ANY_BIZ_SQL = """
            SELECT id, grant_no, receiver_account_id, event_type, template_id, status, biz_ref,
                   sent_at, fail_reason, created_at, updated_at
            FROM subscribe_grant
            WHERE receiver_account_id = ? AND event_type = ? AND status = 'PENDING'
            ORDER BY id
            LIMIT 1
            """;
    private static final String SELECT_BY_RECEIVER_SQL = """
            SELECT id, grant_no, receiver_account_id, event_type, template_id, status, biz_ref,
                   sent_at, fail_reason, created_at, updated_at
            FROM subscribe_grant
            WHERE receiver_account_id = ?
            ORDER BY id DESC
            LIMIT ?
            """;
    private static final String MARK_SENT_SQL = """
            UPDATE subscribe_grant
            SET status = 'SENT', sent_at = ?, fail_reason = NULL, updated_at = ?
            WHERE id = ? AND status = 'PENDING'
            """;
    private static final String MARK_FAILED_SQL = """
            UPDATE subscribe_grant
            SET status = 'FAILED', fail_reason = ?, updated_at = ?
            WHERE id = ? AND status = 'PENDING'
            """;
    private static final String EXPIRE_SQL = """
            UPDATE subscribe_grant
            SET status = 'EXPIRED', updated_at = ?
            WHERE status = 'PENDING' AND created_at < ?
            """;

    private static final RowMapper<SubscribeGrantRecord> MAPPER = (rs, rowNum) -> new SubscribeGrantRecord(
            rs.getLong("id"),
            rs.getString("grant_no"),
            rs.getLong("receiver_account_id"),
            rs.getString("event_type"),
            rs.getString("template_id"),
            rs.getString("status"),
            rs.getString("biz_ref"),
            toInstant(rs.getTimestamp("sent_at")),
            rs.getString("fail_reason"),
            toInstant(rs.getTimestamp("created_at")),
            toInstant(rs.getTimestamp("updated_at")));

    private final JdbcTemplate jdbcTemplate;
    private final StringRedisTemplate redis;

    public SubscribeGrantRepository(JdbcTemplate jdbcTemplate, StringRedisTemplate redis) {
        this.jdbcTemplate = jdbcTemplate;
        this.redis = redis;
    }

    /**
     * 登记一张待下发票据（用户在前端完成订阅授权后调用）。
     * 同一 (receiver, eventType, bizRef) 已存在时由 {@code uk_dedupe} 拒绝，抛
     * {@link org.springframework.dao.DuplicateKeyException}，调用方可视为「已登记」。
     */
    public SubscribeGrantRecord insert(long receiverAccountId, String eventType, String templateId, String bizRef) {
        String grantNo = nextGrantNo();
        Instant now = Instant.now();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(INSERT_SQL, new String[]{"id"});
            ps.setString(1, grantNo);
            ps.setLong(2, receiverAccountId);
            ps.setString(3, eventType);
            ps.setString(4, templateId);
            ps.setString(5, SubscribeGrantRecord.STATUS_PENDING);
            ps.setString(6, bizRef);
            ps.setTimestamp(7, Timestamp.from(now));
            ps.setTimestamp(8, Timestamp.from(now));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return new SubscribeGrantRecord(key == null ? null : key.longValue(), grantNo, receiverAccountId,
                eventType, templateId, SubscribeGrantRecord.STATUS_PENDING, bizRef, null, null, now, now);
    }

    public Optional<SubscribeGrantRecord> findById(long id) {
        return queryOne(SELECT_BY_ID_SQL, id);
    }

    /**
     * 取一张待核销票据：bizRef 非空时精确匹配业务引用，bizRef 为空时取该事件类型最早的 PENDING。
     */
    public Optional<SubscribeGrantRecord> findPending(long receiverAccountId, String eventType, String bizRef) {
        if (bizRef == null) {
            return queryOne(SELECT_PENDING_ANY_BIZ_SQL, receiverAccountId, eventType);
        }
        return queryOne(SELECT_PENDING_WITH_BIZ_SQL, receiverAccountId, eventType, bizRef);
    }

    public List<SubscribeGrantRecord> listByReceiver(long receiverAccountId, int limit) {
        return jdbcTemplate.query(SELECT_BY_RECEIVER_SQL, MAPPER, receiverAccountId, limit);
    }

    /** 核销成功；返回 false 表示票据已被消费/过期（不可重复下发）。 */
    public boolean markSent(long id, Instant sentAt) {
        Instant now = Instant.now();
        return jdbcTemplate.update(MARK_SENT_SQL, Timestamp.from(sentAt), Timestamp.from(now), id) > 0;
    }

    /** 下发失败仅留痕，不回滚业务；返回 false 表示票据已不是 PENDING。 */
    public boolean markFailed(long id, String failReason) {
        String reason = failReason == null ? null : failReason.substring(0, Math.min(failReason.length(), 256));
        return jdbcTemplate.update(MARK_FAILED_SQL, reason, Timestamp.from(Instant.now()), id) > 0;
    }

    /** 将早于 createdBefore 的 PENDING 票据置 EXPIRED，返回影响行数。 */
    public int expirePending(Instant createdBefore) {
        return jdbcTemplate.update(EXPIRE_SQL, Timestamp.from(Instant.now()), Timestamp.from(createdBefore));
    }

    /**
     * Redis 前置去重：{@code notify:{eventType}:{accountNo}:{bizRef}} SETNX，TTL 24h。
     * 返回 true 表示首次（可继续下发），false 表示重复事件。
     */
    public boolean tryAcquireDedupe(String eventType, String accountNo, String bizRef) {
        String key = DEDUPE_PREFIX + eventType + ":" + accountNo + ":" + (bizRef == null ? "none" : bizRef);
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, "1", DEDUPE_TTL));
    }

    private Optional<SubscribeGrantRecord> queryOne(String sql, Object... args) {
        try {
            return Optional.ofNullable(jdbcTemplate.queryForObject(sql, MAPPER, args));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    private static String nextGrantNo() {
        return "SG" + System.currentTimeMillis()
                + String.format("%04d", ThreadLocalRandom.current().nextInt(10_000));
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
