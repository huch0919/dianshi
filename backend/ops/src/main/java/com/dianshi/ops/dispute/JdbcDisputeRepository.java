package com.dianshi.ops.dispute;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * 争议 JDBC 仓储（T085）。
 */
@Repository
public class JdbcDisputeRepository implements DisputeRepository {

    private static final String SELECT_OVERDUE_SQL = """
            SELECT id, dispute_no, order_no, status, decide_deadline, decision_code
            FROM dispute
            WHERE status IN ('OPEN', 'EVIDENCE', 'DECIDING') AND decide_deadline < ?
            ORDER BY decide_deadline
            """;
    private static final String MARK_TIMED_OUT_SQL = """
            UPDATE dispute
            SET status = 'DECIDED', decided_at = ?, decision_code = ?
            WHERE dispute_no = ? AND status IN ('OPEN', 'EVIDENCE', 'DECIDING')
            """;

    private static final RowMapper<Dispute> MAPPER = (rs, rowNum) -> new Dispute(
            rs.getLong("id"),
            rs.getString("dispute_no"),
            rs.getString("order_no"),
            DisputeStateMachine.valueOf(rs.getString("status")),
            toInstant(rs.getTimestamp("decide_deadline")),
            rs.getString("decision_code"));

    private final JdbcTemplate jdbcTemplate;

    public JdbcDisputeRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public List<Dispute> findOverdue(Instant now) {
        return jdbcTemplate.query(SELECT_OVERDUE_SQL, MAPPER, Timestamp.from(now));
    }

    @Override
    public int markTimedOut(String disputeNo, Instant decidedAt, String decisionCode) {
        return jdbcTemplate.update(MARK_TIMED_OUT_SQL,
                Timestamp.from(decidedAt), decisionCode, disputeNo);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
