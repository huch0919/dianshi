package com.dianshi.safety.insurance;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * 保单绑定 JDBC 仓储（T082）。
 */
@Repository
public class JdbcPolicyRepository implements PolicyRepository {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private static final String INSERT_SQL = """
            INSERT INTO policy_binding (policy_no, lesson_no, premium_fen, status)
            VALUES (?, ?, ?, ?)
            """;
    private static final String SELECT_BY_LESSON_SQL = """
            SELECT id, policy_no, lesson_no, premium_fen, status
            FROM policy_binding
            WHERE lesson_no = ? AND status = 'BOUND'
            """;

    private static final RowMapper<Policy> MAPPER = (rs, rowNum) -> new Policy(
            rs.getLong("id"),
            rs.getString("policy_no"),
            rs.getString("lesson_no"),
            rs.getLong("premium_fen"),
            Policy.Status.valueOf(rs.getString("status")));

    private final JdbcTemplate jdbcTemplate;

    public JdbcPolicyRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Policy save(Policy policy) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, policy.policyNo());
            ps.setString(2, policy.lessonNo());
            ps.setLong(3, policy.premiumFen());
            ps.setString(4, policy.status().name());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return new Policy(key == null ? policy.id() : key.longValue(), policy.policyNo(),
                policy.lessonNo(), policy.premiumFen(), policy.status());
    }

    @Override
    public Optional<Policy> findByLessonNo(String lessonNo) {
        return jdbcTemplate.query(SELECT_BY_LESSON_SQL, MAPPER, lessonNo).stream().findFirst();
    }

    /** 保单号生成（PL + UTC 时间戳 + 4 位随机）。 */
    static String nextPolicyNo() {
        return "PL" + STAMP.format(Instant.now()) + ThreadLocalRandom.current().nextInt(1000, 9999);
    }
}
