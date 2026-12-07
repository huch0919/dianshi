package com.dianshi.catalog.credential;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * credential 仓储（JdbcTemplate 直查）。
 */
@Repository
public class CredentialRepository {

    private static final String SELECT = """
            SELECT credential_no, teacher_no, type, cert_no, issued_at, expire_at, channel,
                   verified_at, file_ref, status
            FROM credential
            """;

    private final JdbcTemplate jdbcTemplate;

    public CredentialRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insert(CredentialRecord credential) {
        jdbcTemplate.update("""
                INSERT INTO credential (credential_no, teacher_no, type, cert_no, issued_at, expire_at,
                                        channel, verified_at, file_ref, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                credential.credentialNo(),
                credential.teacherNo(),
                credential.type(),
                credential.certNo(),
                credential.issuedAt(),
                credential.expireAt(),
                credential.channel(),
                toTimestamp(credential.verifiedAt()),
                credential.fileRef(),
                credential.status());
    }

    public Optional<CredentialRecord> findByCredentialNo(String credentialNo) {
        return jdbcTemplate.query(SELECT + " WHERE credential_no = ?", this::map, credentialNo)
                .stream()
                .findFirst();
    }

    /** 教师名下全部资质材料（导出端口使用，T103）。 */
    public java.util.List<CredentialRecord> listByTeacherNo(String teacherNo) {
        return jdbcTemplate.query(SELECT + " WHERE teacher_no = ? ORDER BY id", this::map, teacherNo);
    }

    private CredentialRecord map(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new CredentialRecord(
                rs.getString("credential_no"),
                rs.getString("teacher_no"),
                rs.getString("type"),
                rs.getString("cert_no"),
                rs.getObject("issued_at", java.time.LocalDate.class),
                rs.getObject("expire_at", java.time.LocalDate.class),
                rs.getString("channel"),
                toInstant(rs.getTimestamp("verified_at")),
                rs.getString("file_ref"),
                rs.getString("status"));
    }

    private static Timestamp toTimestamp(Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
