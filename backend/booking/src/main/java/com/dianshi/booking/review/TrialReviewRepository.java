package com.dianshi.booking.review;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * trial_review 表 JDBC 仓储（record + JdbcTemplate，风格照 demand）。scores JSON 列经
 * Jackson 序列化写入、反序列化读出；uk_trial_reviewer 冲突抛 DuplicateKeyException，
 * 由应用层翻译为 409。
 */
@Repository
public class TrialReviewRepository {

    private static final String INSERT_SQL = """
            INSERT INTO trial_review (review_no, trial_no, reviewer_role, reviewer_account_id,
                                      scores, content, proxy_flag)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_SQL = """
            SELECT id, review_no, trial_no, reviewer_role, reviewer_account_id, scores, content,
                   proxy_flag, created_at
            FROM trial_review
            """;

    private static final TypeReference<Map<String, Integer>> SCORES = new TypeReference<>() {
    };

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public TrialReviewRepository(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
    }

    /** 插入评价；uk_trial_reviewer 冲突抛 {@link org.springframework.dao.DuplicateKeyException}。 */
    public void insert(TrialReview review) {
        jdbcTemplate.update(INSERT_SQL, review.reviewNo(), review.trialNo(), review.reviewerRole(),
                review.reviewerAccountId(), toJson(review.scores()), review.content(), review.proxyFlag());
    }

    /** 试课的全部评价（三方各自一条，任一缺失不影响其他方可见）。 */
    public List<TrialReview> findByTrialNo(String trialNo) {
        return jdbcTemplate.query(SELECT_SQL + " WHERE trial_no = ? ORDER BY id", this::mapReview, trialNo);
    }

    // ---------------------------------------------------------------- row mapping

    private TrialReview mapReview(ResultSet rs, int rowNum) throws SQLException {
        Timestamp createdAt = rs.getTimestamp("created_at");
        return new TrialReview(
                rs.getLong("id"),
                rs.getString("review_no"),
                rs.getString("trial_no"),
                rs.getString("reviewer_role"),
                rs.getLong("reviewer_account_id"),
                readJson(rs, "scores"),
                rs.getString("content"),
                rs.getBoolean("proxy_flag"),
                createdAt == null ? null : createdAt.toInstant());
    }

    // ---------------------------------------------------------------- helpers

    private String toJson(Map<String, Integer> scores) {
        try {
            return objectMapper.writeValueAsString(scores);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("scores JSON 序列化失败", e);
        }
    }

    private Map<String, Integer> readJson(ResultSet rs, String column) throws SQLException {
        String json = rs.getString(column);
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, SCORES);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("scores JSON 解析失败：" + column, e);
        }
    }
}
