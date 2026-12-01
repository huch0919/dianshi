package com.dianshi.common.mq;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcOutboxRepository implements OutboxRepository {

    private static final String INSERT_SQL = """
            INSERT INTO outbox_message (event_type, aggregate_no, payload, status, retry_count, next_retry_at)
            VALUES (?, ?, ?, 'PENDING', 0, ?)
            """;
    private static final String SELECT_DUE_SQL = """
            SELECT id, event_type, aggregate_no, payload, status, retry_count, next_retry_at
            FROM outbox_message
            WHERE status = 'PENDING' AND (next_retry_at IS NULL OR next_retry_at <= ?)
            ORDER BY id
            LIMIT ?
            """;

    private final JdbcTemplate jdbcTemplate;

    public JdbcOutboxRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public long insert(String eventType, String aggregateNo, String payload) {
        Instant now = Instant.now();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            var ps = connection.prepareStatement(INSERT_SQL, new String[]{"id"});
            ps.setString(1, eventType);
            ps.setString(2, aggregateNo);
            ps.setString(3, payload);
            ps.setTimestamp(4, Timestamp.from(now));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? 0L : key.longValue();
    }

    @Override
    public List<OutboxMessage> findDue(Instant now, int limit) {
        return jdbcTemplate.query(SELECT_DUE_SQL, (rs, rowNum) -> new OutboxMessage(
                rs.getLong("id"),
                rs.getString("event_type"),
                rs.getString("aggregate_no"),
                rs.getString("payload"),
                rs.getString("status"),
                rs.getInt("retry_count"),
                toInstant(rs.getTimestamp("next_retry_at"))), Timestamp.from(now), limit);
    }

    @Override
    public int markSent(long id) {
        return jdbcTemplate.update("""
                UPDATE outbox_message SET status = 'SENT', next_retry_at = NULL
                WHERE id = ? AND status = 'PENDING'
                """, id);
    }

    @Override
    public int markFailed(long id, int retryCount, Instant nextRetryAt) {
        return jdbcTemplate.update("""
                UPDATE outbox_message SET retry_count = ?, next_retry_at = ?
                WHERE id = ? AND status = 'PENDING'
                """, retryCount, Timestamp.from(nextRetryAt), id);
    }

    @Override
    public int markDead(long id, int retryCount) {
        return jdbcTemplate.update("""
                UPDATE outbox_message SET status = 'FAILED', retry_count = ?, next_retry_at = NULL
                WHERE id = ? AND status = 'PENDING'
                """, retryCount, id);
    }

    private Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
