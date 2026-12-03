package com.dianshi.reputation.domain;

import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * 评价 JDBC 仓储（T068，契约 review 表 + uk_order_reviewer）。
 * <p>
 * 一单一评：{@code uk_order_reviewer (lesson_no, reviewer_role, reviewer_account_id)}，
 * {@code existsByLessonAndReviewer} 预检 + 数据库唯一约束兜底；冲突抛
 * {@link DuplicateKeyException}，由服务层映射为 409。
 */
@Repository
public class JdbcReviewRepository implements ReviewRepository {

    private static final String INSERT_SQL = """
            INSERT INTO review (review_no, order_no, lesson_no, teacher_id, reviewer_role,
                                reviewer_account_id, scores, content, weight_bps, weight_reason,
                                proxy_flag, status, created_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String SELECT_SQL = """
            SELECT id, review_no, order_no, lesson_no, teacher_id, reviewer_role,
                   reviewer_account_id, scores, content, weight_bps, weight_reason,
                   proxy_flag, status, created_at
            FROM review
            """;

    private static final RowMapper<Review> ROW_MAPPER = (rs, rowNum) -> new Review(
            rs.getLong("id"),
            rs.getString("review_no"),
            rs.getString("order_no"),
            rs.getString("lesson_no"),
            rs.getLong("teacher_id"),
            Review.ReviewerRole.valueOf(rs.getString("reviewer_role")),
            rs.getLong("reviewer_account_id"),
            ReviewScoresJson.parse(rs.getString("scores")),
            rs.getString("content"),
            rs.getInt("weight_bps"),
            rs.getString("weight_reason"),
            rs.getBoolean("proxy_flag"),
            Review.ReviewStatus.valueOf(rs.getString("status")),
            rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbcTemplate;

    public JdbcReviewRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Review save(Review review) {
        jdbcTemplate.update(INSERT_SQL,
                review.reviewNo(),
                review.orderNo(),
                review.lessonNo(),
                review.teacherId(),
                review.reviewerRole().name(),
                review.reviewerAccountId(),
                ReviewScoresJson.write(review.scores()),
                review.content(),
                review.weightBps(),
                review.weightReason(),
                review.proxyFlag(),
                review.status().name(),
                java.sql.Timestamp.from(review.createdAt()));
        return review;
    }

    @Override
    public boolean existsByLessonAndReviewer(String lessonNo, Review.ReviewerRole role, long accountId) {
        Long count = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM review
                WHERE lesson_no = ? AND reviewer_role = ? AND reviewer_account_id = ?
                """, Long.class, lessonNo, role.name(), accountId);
        return count != null && count > 0;
    }

    @Override
    public Optional<Review> findByReviewNo(String reviewNo) {
        var rows = jdbcTemplate.query(SELECT_SQL + " WHERE review_no = ?", ROW_MAPPER, reviewNo);
        return rows.stream().findFirst();
    }

    @Override
    public java.util.List<Review> findByTeacherId(long teacherId) {
        return jdbcTemplate.query(
                SELECT_SQL + " WHERE teacher_id = ? ORDER BY created_at DESC", ROW_MAPPER, teacherId);
    }

    @Override
    public java.util.List<Review> findByStatus(Review.ReviewStatus status) {
        return jdbcTemplate.query(SELECT_SQL + " WHERE status = ?", ROW_MAPPER, status.name());
    }

    /** scores JSON 序列化/反序列化（四键固定序，缺一即解析失败）。 */
    static final class ReviewScoresJson {

        private ReviewScoresJson() {
        }

        static String write(ReviewScores scores) {
            return "{\"clarity\":" + scores.clarity()
                    + ",\"patience\":" + scores.patience()
                    + ",\"effectiveness\":" + scores.effectiveness()
                    + ",\"punctuality\":" + scores.punctuality() + "}";
        }

        static ReviewScores parse(String json) {
            // 简化解析：按固定键序提取（生产可换 Jackson）；四键缺一即构造失败
            int clarity = extract(json, "clarity");
            int patience = extract(json, "patience");
            int effectiveness = extract(json, "effectiveness");
            int punctuality = extract(json, "punctuality");
            return new ReviewScores(clarity, patience, effectiveness, punctuality);
        }

        private static int extract(String json, String key) {
            String marker = "\"" + key + "\":";
            int start = json.indexOf(marker);
            if (start < 0) {
                throw new IllegalArgumentException("scores JSON 缺少维度：" + key);
            }
            start += marker.length();
            int end = json.indexOf(',', start);
            if (end < 0) {
                end = json.indexOf('}', start);
            }
            return Integer.parseInt(json.substring(start, end).trim());
        }
    }
}
