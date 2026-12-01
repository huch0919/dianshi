package com.dianshi.common.idempotency;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcIdempotencyRepository implements IdempotencyRepository {

    private static final String SELECT_SQL = """
            SELECT idem_key, scope, request_hash, result_ref, created_at
            FROM idempotency_record WHERE idem_key = ?
            """;
    private static final String INSERT_SQL = """
            INSERT INTO idempotency_record (idem_key, scope, request_hash, result_ref, created_at)
            VALUES (?, ?, ?, NULL, ?)
            """;
    private static final String MARK_SUCCEEDED_SQL = """
            UPDATE idempotency_record SET result_ref = ?
            WHERE idem_key = ? AND result_ref IS NULL
            """;
    private static final String DELETE_UNFINISHED_SQL = """
            DELETE FROM idempotency_record WHERE idem_key = ? AND result_ref IS NULL
            """;

    private final JdbcTemplate jdbcTemplate;

    public JdbcIdempotencyRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<IdempotencyRecord> find(String idemKey) {
        List<IdempotencyRecord> rows = jdbcTemplate.query(SELECT_SQL, (rs, rowNum) -> new IdempotencyRecord(
                rs.getString("idem_key"),
                rs.getString("scope"),
                rs.getString("request_hash"),
                rs.getString("result_ref"),
                toInstant(rs.getTimestamp("created_at"))), idemKey);
        return rows.stream().findFirst();
    }

    @Override
    public boolean insert(IdempotencyRecord record) {
        try {
            jdbcTemplate.update(INSERT_SQL,
                    record.idemKey(),
                    record.scope(),
                    record.requestHash(),
                    Timestamp.from(record.createdAt()));
            return true;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }

    @Override
    public int markSucceeded(String idemKey, String resultRef) {
        return jdbcTemplate.update(MARK_SUCCEEDED_SQL, resultRef, idemKey);
    }

    @Override
    public int deleteUnfinished(String idemKey) {
        return jdbcTemplate.update(DELETE_UNFINISHED_SQL, idemKey);
    }

    private Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
