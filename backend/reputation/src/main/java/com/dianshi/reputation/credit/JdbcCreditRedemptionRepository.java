package com.dianshi.reputation.credit;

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
 * 积分兑换记录 JDBC 仓储（T106，表 {@code credit_redemption}）。
 * <p>
 * 只读写权益记录，不触达任何资金表；{@code uk_active_item} 借助生成列 active_marker
 * 保证同一教师同一权益同时只有一条 APPLIED 记录，历史记录（EXPIRED/REVOKED）不受约束。
 */
@Repository
public class JdbcCreditRedemptionRepository implements CreditRedemptionRepository {

    private static final String INSERT_SQL = """
            INSERT INTO credit_redemption
                (redemption_no, teacher_id, item_type, cost_points, snapshot_id, benefit_value,
                 status, effective_from, expires_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_ACTIVE_SQL = """
            SELECT id, redemption_no, teacher_id, item_type, cost_points, snapshot_id, benefit_value,
                   status, effective_from, expires_at
            FROM credit_redemption
            WHERE teacher_id = ? AND item_type = ? AND status = 'APPLIED'
              AND (expires_at IS NULL OR expires_at > ?)
            ORDER BY effective_from DESC
            LIMIT 1
            """;
    private static final String EXPIRE_STALE_SQL = """
            UPDATE credit_redemption
            SET status = 'EXPIRED'
            WHERE teacher_id = ? AND item_type = ? AND status = 'APPLIED'
              AND expires_at IS NOT NULL AND expires_at <= ?
            """;
    private static final String SUM_COST_SQL =
            "SELECT COALESCE(SUM(cost_points), 0) FROM credit_redemption WHERE teacher_id = ?";
    private static final String SELECT_BY_TEACHER_SQL = """
            SELECT id, redemption_no, teacher_id, item_type, cost_points, snapshot_id, benefit_value,
                   status, effective_from, expires_at
            FROM credit_redemption
            WHERE teacher_id = ?
            ORDER BY effective_from DESC, id DESC
            """;

    private static final RowMapper<CreditRedemption> MAPPER = (rs, rowNum) -> {
        long snapshotId = rs.getLong("snapshot_id");
        Long snapshotRef = rs.wasNull() ? null : snapshotId;
        return new CreditRedemption(
                rs.getLong("id"),
                rs.getString("redemption_no"),
                rs.getLong("teacher_id"),
                CreditRedemption.ItemType.valueOf(rs.getString("item_type")),
                rs.getInt("cost_points"),
                snapshotRef,
                rs.getString("benefit_value"),
                CreditRedemption.Status.valueOf(rs.getString("status")),
                toInstant(rs.getTimestamp("effective_from")),
                toInstant(rs.getTimestamp("expires_at")),
                null);
    };

    private final JdbcTemplate jdbcTemplate;

    public JdbcCreditRedemptionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public CreditRedemption save(CreditRedemption redemption) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, redemption.redemptionNo());
            ps.setLong(2, redemption.teacherId());
            ps.setString(3, redemption.itemType().name());
            ps.setInt(4, redemption.costPoints());
            if (redemption.snapshotId() == null) {
                ps.setNull(5, java.sql.Types.BIGINT);
            } else {
                ps.setLong(5, redemption.snapshotId());
            }
            ps.setString(6, redemption.benefitValue());
            ps.setString(7, redemption.status().name());
            ps.setTimestamp(8, Timestamp.from(redemption.effectiveFrom()));
            if (redemption.expiresAt() == null) {
                ps.setNull(9, java.sql.Types.TIMESTAMP);
            } else {
                ps.setTimestamp(9, Timestamp.from(redemption.expiresAt()));
            }
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return new CreditRedemption(key == null ? redemption.id() : key.longValue(),
                redemption.redemptionNo(), redemption.teacherId(), redemption.itemType(),
                redemption.costPoints(), redemption.snapshotId(), redemption.benefitValue(),
                redemption.status(), redemption.effectiveFrom(), redemption.expiresAt(),
                redemption.remainingPoints());
    }

    @Override
    public Optional<CreditRedemption> findActive(long teacherId, CreditRedemption.ItemType itemType,
                                                 Instant now) {
        return jdbcTemplate.query(SELECT_ACTIVE_SQL, MAPPER,
                teacherId, itemType.name(), Timestamp.from(now)).stream().findFirst();
    }

    @Override
    public int expireStale(long teacherId, CreditRedemption.ItemType itemType, Instant now) {
        return jdbcTemplate.update(EXPIRE_STALE_SQL, teacherId, itemType.name(), Timestamp.from(now));
    }

    @Override
    public int sumCostPoints(long teacherId) {
        Integer sum = jdbcTemplate.queryForObject(SUM_COST_SQL, Integer.class, teacherId);
        return sum == null ? 0 : sum;
    }

    @Override
    public List<CreditRedemption> findByTeacher(long teacherId) {
        return jdbcTemplate.query(SELECT_BY_TEACHER_SQL, MAPPER, teacherId);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
