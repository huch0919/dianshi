package com.dianshi.safety.trip;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * trip_point 表 JDBC 仓储（002 移动端 T061）。
 *
 * <p>append-only：本类只提供 INSERT 与查询，以及保留期的「仅清坐标」更新；
 * 物理删除由库层 {@code trip_point_no_delete} 触发器拒绝（与 safety_event 同构）。</p>
 */
@Repository
public class TripPointRepository {

    private static final String COLUMNS = """
            id, point_no, lesson_no, point_type, latitude, longitude, accuracy_m,
            source, recorded_at, created_at
            """;

    private static final RowMapper<TripPoint> ROW_MAPPER = (rs, rowNum) -> new TripPoint(
            rs.getLong("id"),
            rs.getString("point_no"),
            rs.getString("lesson_no"),
            rs.getString("point_type"),
            nullableDouble(rs.getObject("latitude")),
            nullableDouble(rs.getObject("longitude")),
            nullableInt(rs.getObject("accuracy_m")),
            rs.getString("source"),
            toInstant(rs.getTimestamp("recorded_at")),
            toInstant(rs.getTimestamp("created_at")));

    private final JdbcTemplate jdbcTemplate;

    public TripPointRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 追加一个位置点，返回自增主键。 */
    public long insert(TripPoint point) {
        Instant createdAt = point.createdAt() == null ? Instant.now() : point.createdAt();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            var ps = con.prepareStatement("""
                    INSERT INTO trip_point
                        (point_no, lesson_no, point_type, latitude, longitude, accuracy_m,
                         source, recorded_at, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, new String[]{"id"});
            ps.setString(1, point.pointNo());
            ps.setString(2, point.lessonNo());
            ps.setString(3, point.pointType());
            ps.setObject(4, point.latitude());
            ps.setObject(5, point.longitude());
            ps.setObject(6, point.accuracyM());
            ps.setString(7, point.source());
            ps.setTimestamp(8, Timestamp.from(point.recordedAt()));
            ps.setTimestamp(9, Timestamp.from(createdAt));
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? 0L : key.longValue();
    }

    /** 该课次最近一个位置点（家长查看行程用）。 */
    public Optional<TripPoint> findLatestByLesson(String lessonNo) {
        return jdbcTemplate.query("SELECT " + COLUMNS + """
                FROM trip_point WHERE lesson_no = ? ORDER BY recorded_at DESC, id DESC LIMIT 1
                """, ROW_MAPPER, lessonNo).stream().findFirst();
    }

    /** 该课次位置点（按采集时间正序，最多 limit 条最新记录）。 */
    public List<TripPoint> listByLesson(String lessonNo, int limit) {
        return jdbcTemplate.query("SELECT " + COLUMNS + """
                FROM trip_point WHERE lesson_no = ? ORDER BY recorded_at DESC, id DESC LIMIT ?
                """, ROW_MAPPER, lessonNo, limit);
    }

    /**
     * 保留期清理：早于 before 的位置点仅清空坐标，point_type/lesson_no/recorded_at 等元数据保留。
     *
     * @return 受影响行数
     */
    public int purgeCoordinatesBefore(Instant before) {
        return jdbcTemplate.update("""
                UPDATE trip_point
                SET latitude = NULL, longitude = NULL
                WHERE recorded_at < ? AND (latitude IS NOT NULL OR longitude IS NOT NULL)
                """, Timestamp.from(before));
    }

    /** 生成位置点编号（TP + 时间戳 + 随机段，与 demand_no 同风格）。 */
    public static String nextPointNo() {
        return "TP" + System.currentTimeMillis()
                + String.format("%04d", ThreadLocalRandom.current().nextInt(10_000));
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static Double nullableDouble(Object value) {
        return value == null ? null : ((Number) value).doubleValue();
    }

    private static Integer nullableInt(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }
}
