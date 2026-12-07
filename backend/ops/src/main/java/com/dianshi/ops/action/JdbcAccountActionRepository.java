package com.dianshi.ops.action;

import java.sql.PreparedStatement;
import java.sql.Statement;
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
 * 运营处置动作 JDBC 仓储（T087）。
 */
@Repository
public class JdbcAccountActionRepository implements AccountActionRepository {

    private static final String INSERT_SQL = """
            INSERT INTO account_action
                (action_no, target_no, action_type, status, reason, requester_id, reviewer_id,
                 created_at, reviewed_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_BY_NO_SQL = """
            SELECT id, action_no, target_no, action_type, status, reason,
                   requester_id, reviewer_id, created_at, reviewed_at
            FROM account_action
            WHERE action_no = ?
            """;
    private static final String MARK_REVIEWED_SQL = """
            UPDATE account_action
            SET status = ?, reviewer_id = ?, reviewed_at = ?
            WHERE action_no = ?
            """;
    private static final String ACTIVE_ENFORCEMENTS_SQL = """
            SELECT id, action_no, target_no, action_type, status, reason,
                   requester_id, reviewer_id, created_at, reviewed_at
            FROM account_action
            WHERE status = 'APPROVED' AND action_type IN ('FREEZE', 'REMOVE')
            ORDER BY id
            """;

    private static final RowMapper<AccountAction> MAPPER = (rs, rowNum) -> {
        long reviewerId = rs.getLong("reviewer_id");
        Long reviewer = rs.wasNull() ? null : reviewerId;
        return new AccountAction(
                rs.getLong("id"),
                rs.getString("action_no"),
                rs.getString("target_no"),
                AccountAction.ActionType.valueOf(rs.getString("action_type")),
                AccountAction.Status.valueOf(rs.getString("status")),
                rs.getString("reason"),
                rs.getLong("requester_id"),
                reviewer,
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("reviewed_at")));
    };

    private final JdbcTemplate jdbcTemplate;

    public JdbcAccountActionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public AccountAction save(AccountAction action) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, action.actionNo());
            ps.setString(2, action.targetNo());
            ps.setString(3, action.actionType().name());
            ps.setString(4, action.status().name());
            ps.setString(5, action.reason());
            ps.setLong(6, action.requesterId());
            if (action.reviewerId() == null) {
                ps.setNull(7, java.sql.Types.BIGINT);
            } else {
                ps.setLong(7, action.reviewerId());
            }
            ps.setTimestamp(8, Timestamp.from(action.createdAt()));
            if (action.reviewedAt() == null) {
                ps.setNull(9, java.sql.Types.TIMESTAMP);
            } else {
                ps.setTimestamp(9, Timestamp.from(action.reviewedAt()));
            }
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return new AccountAction(key == null ? action.id() : key.longValue(), action.actionNo(),
                action.targetNo(), action.actionType(), action.status(), action.reason(),
                action.requesterId(), action.reviewerId(), action.createdAt(), action.reviewedAt());
    }

    @Override
    public Optional<AccountAction> findByActionNo(String actionNo) {
        return jdbcTemplate.query(SELECT_BY_NO_SQL, MAPPER, actionNo).stream().findFirst();
    }

    @Override
    public int markReviewed(String actionNo, AccountAction.Status status, long reviewerId, Instant reviewedAt) {
        return jdbcTemplate.update(MARK_REVIEWED_SQL, status.name(), reviewerId,
                Timestamp.from(reviewedAt), actionNo);
    }

    @Override
    public List<AccountAction> findActiveEnforcements() {
        return jdbcTemplate.query(ACTIVE_ENFORCEMENTS_SQL, MAPPER);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
