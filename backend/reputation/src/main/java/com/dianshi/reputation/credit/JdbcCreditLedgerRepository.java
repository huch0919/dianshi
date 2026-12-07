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
 * 积分事件与快照 JDBC 仓储（T070，data-model §10）：
 * <ul>
 *   <li>{@code credit_event} 只提供插入与按教师/时间窗查询，<b>不提供 update/delete</b>；
 *       数据库触发器再兜底拒绝 UPDATE/DELETE（append-only）；</li>
 *   <li>{@code uk_source_type (source_no, event_type)} 保证同一事实不重复计分；</li>
 *   <li>快照按 {@code uk_teacher_snapshot (teacher_id, snapshot_at)} 幂等写入（重复生成覆盖同刻快照）。</li>
 * </ul>
 */
@Repository
public class JdbcCreditLedgerRepository implements CreditLedgerRepository {

    private static final String INSERT_EVENT_SQL = """
            INSERT INTO credit_event (event_no, teacher_id, event_type, source_no, delta, occurred_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """;
    /**
     * 回放取「快照时点之后」的事件（occurred_at > snapshotAt），避免与快照内已聚合事件重复计算；
     * to 为闭区间（目标时点含）。
     */
    private static final String SELECT_EVENTS_SQL = """
            SELECT id, event_no, teacher_id, event_type, source_no, delta, occurred_at
            FROM credit_event
            WHERE teacher_id = ? AND occurred_at > ? AND occurred_at <= ?
            ORDER BY occurred_at, id
            """;
    private static final String SELECT_LATEST_SNAPSHOT_SQL = """
            SELECT id, teacher_id, snapshot_at, score, exposure_quota, priority_level, fee_tier
            FROM credit_snapshot
            WHERE teacher_id = ? AND snapshot_at <= ?
            ORDER BY snapshot_at DESC
            LIMIT 1
            """;
    private static final String SELECT_SNAPSHOTS_SQL = """
            SELECT id, teacher_id, snapshot_at, score, exposure_quota, priority_level, fee_tier
            FROM credit_snapshot
            WHERE teacher_id = ?
            ORDER BY snapshot_at
            """;
    private static final String UPSERT_SNAPSHOT_SQL = """
            INSERT INTO credit_snapshot (teacher_id, snapshot_at, score, exposure_quota, priority_level, fee_tier)
            VALUES (?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                score = VALUES(score),
                exposure_quota = VALUES(exposure_quota),
                priority_level = VALUES(priority_level),
                fee_tier = VALUES(fee_tier)
            """;
    private static final String SELECT_SNAPSHOT_ID_SQL =
            "SELECT id FROM credit_snapshot WHERE teacher_id = ? AND snapshot_at = ?";
    private static final String SELECT_MAX_EVENT_ID_SQL =
            "SELECT COALESCE(MAX(id), 0) FROM credit_event WHERE teacher_id = ? AND occurred_at <= ?";
    private static final String UPDATE_LAST_EVENT_SQL =
            "UPDATE credit_snapshot SET last_event_id = ? WHERE teacher_id = ? AND snapshot_at = ?";

    private static final RowMapper<CreditEvent> EVENT_MAPPER = (rs, rowNum) -> new CreditEvent(
            rs.getLong("id"),
            rs.getString("event_no"),
            rs.getLong("teacher_id"),
            CreditEvent.CreditEventType.valueOf(rs.getString("event_type")),
            rs.getString("source_no"),
            rs.getInt("delta"),
            toInstant(rs.getTimestamp("occurred_at")));

    private static final RowMapper<CreditSnapshot> SNAPSHOT_MAPPER = (rs, rowNum) -> new CreditSnapshot(
            rs.getLong("id"),
            rs.getLong("teacher_id"),
            toInstant(rs.getTimestamp("snapshot_at")),
            rs.getInt("score"),
            rs.getInt("exposure_quota"),
            rs.getInt("priority_level"),
            rs.getString("fee_tier"));

    private final JdbcTemplate jdbcTemplate;

    public JdbcCreditLedgerRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public CreditEvent appendEvent(CreditEvent event) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT_EVENT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, event.eventNo());
            ps.setLong(2, event.teacherId());
            ps.setString(3, event.eventType().name());
            ps.setString(4, event.sourceNo());
            ps.setInt(5, event.delta());
            ps.setTimestamp(6, Timestamp.from(event.occurredAt()));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return new CreditEvent(key == null ? event.id() : key.longValue(), event.eventNo(),
                event.teacherId(), event.eventType(), event.sourceNo(), event.delta(), event.occurredAt());
    }

    @Override
    public List<CreditEvent> findEventsByTeacher(long teacherId, Instant from, Instant to) {
        Instant effectiveFrom = from == null ? Instant.EPOCH : from;
        Instant effectiveTo = to == null ? Instant.now() : to;
        return jdbcTemplate.query(SELECT_EVENTS_SQL, EVENT_MAPPER, teacherId,
                Timestamp.from(effectiveFrom), Timestamp.from(effectiveTo));
    }

    @Override
    public Optional<CreditSnapshot> findLatestSnapshot(long teacherId, Instant before) {
        Instant effectiveBefore = before == null ? Instant.now() : before;
        return jdbcTemplate.query(SELECT_LATEST_SNAPSHOT_SQL, SNAPSHOT_MAPPER,
                teacherId, Timestamp.from(effectiveBefore)).stream().findFirst();
    }

    @Override
    public List<CreditSnapshot> findSnapshotsByTeacher(long teacherId) {
        return jdbcTemplate.query(SELECT_SNAPSHOTS_SQL, SNAPSHOT_MAPPER, teacherId);
    }

    @Override
    public CreditSnapshot saveSnapshot(CreditSnapshot snapshot) {
        Timestamp snapshotAt = Timestamp.from(snapshot.snapshotAt());
        jdbcTemplate.update(UPSERT_SNAPSHOT_SQL,
                snapshot.teacherId(),
                snapshotAt,
                snapshot.score(),
                snapshot.exposureQuota(),
                snapshot.priorityLevel(),
                snapshot.feeTier());
        Long id = jdbcTemplate.queryForObject(SELECT_SNAPSHOT_ID_SQL, Long.class,
                snapshot.teacherId(), snapshotAt);
        // last_event_id：快照时点（含）已聚合的最后一条事件，便于运维核对回放范围
        Number lastEventId = jdbcTemplate.queryForObject(SELECT_MAX_EVENT_ID_SQL, Number.class,
                snapshot.teacherId(), snapshotAt);
        long lastEvent = lastEventId == null ? 0L : lastEventId.longValue();
        jdbcTemplate.update(UPDATE_LAST_EVENT_SQL, lastEvent, snapshot.teacherId(), snapshotAt);
        return new CreditSnapshot(id == null ? snapshot.id() : id, snapshot.teacherId(),
                snapshot.snapshotAt(), snapshot.score(), snapshot.exposureQuota(),
                snapshot.priorityLevel(), snapshot.feeTier());
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
