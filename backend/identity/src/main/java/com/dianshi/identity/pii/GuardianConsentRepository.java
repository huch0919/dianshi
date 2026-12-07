package com.dianshi.identity.pii;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * pii_guardian_consent 表 JDBC 仓储（ds_pii 库，经 piiJdbcTemplate 注入）。
 * 时间统一以 UTC 字面量写入 DATETIME(3)、按 UTC 字面量读出，与 {@link PiiPersonRepository} 一致。
 */
@Repository
public class GuardianConsentRepository {

    private static final String INSERT_SQL = """
            INSERT INTO pii_guardian_consent (consent_ref, person_ref, scope, granted_at, revoked_at,
                                              channel, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_BY_CONSENT_REF_SQL = """
            SELECT consent_ref, person_ref, scope, granted_at, revoked_at, channel
            FROM pii_guardian_consent
            WHERE consent_ref = ?
            """;
    private static final String SELECT_BY_PERSON_REF_SQL = """
            SELECT consent_ref, person_ref, scope, granted_at, revoked_at, channel
            FROM pii_guardian_consent
            WHERE person_ref = ?
            ORDER BY granted_at, id
            """;

    private static final RowMapper<GuardianConsentRecord> ROW_MAPPER = (rs, rowNum) -> new GuardianConsentRecord(
            rs.getString("consent_ref"),
            rs.getString("person_ref"),
            rs.getString("scope"),
            toInstant(rs.getObject("granted_at", LocalDateTime.class)),
            toInstant(rs.getObject("revoked_at", LocalDateTime.class)),
            rs.getString("channel"));

    private final JdbcTemplate jdbcTemplate;

    public GuardianConsentRepository(@Qualifier("piiJdbcTemplate") JdbcTemplate piiJdbcTemplate) {
        this.jdbcTemplate = piiJdbcTemplate;
    }

    /** 插入授权记录并返回自增主键 id；consent_ref 重复由 uk_consent_ref 拒绝。 */
    public long insert(GuardianConsentRecord record) {
        LocalDateTime now = LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC);
        LocalDateTime grantedAt = LocalDateTime.ofInstant(
                record.grantedAt() != null ? record.grantedAt() : Instant.now(), ZoneOffset.UTC);
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, record.consentRef());
            ps.setString(2, record.personRef());
            ps.setString(3, record.scopeJson());
            ps.setObject(4, grantedAt);
            if (record.revokedAt() == null) {
                ps.setNull(5, Types.TIMESTAMP);
            } else {
                ps.setObject(5, LocalDateTime.ofInstant(record.revokedAt(), ZoneOffset.UTC));
            }
            ps.setString(6, record.channel());
            ps.setObject(7, now);
            ps.setObject(8, now);
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("pii_guardian_consent 插入未返回自增主键");
        }
        return key.longValue();
    }

    /** 按引用查询授权记录。 */
    public Optional<GuardianConsentRecord> findByConsentRef(String consentRef) {
        List<GuardianConsentRecord> records =
                jdbcTemplate.query(SELECT_BY_CONSENT_REF_SQL, ROW_MAPPER, consentRef);
        return records.stream().findFirst();
    }

    /** 按人员引用查询其全部授权记录（导出端口使用，T101）。 */
    public List<GuardianConsentRecord> findByPersonRef(String personRef) {
        return jdbcTemplate.query(SELECT_BY_PERSON_REF_SQL, ROW_MAPPER, personRef);
    }

    private static Instant toInstant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }
}
