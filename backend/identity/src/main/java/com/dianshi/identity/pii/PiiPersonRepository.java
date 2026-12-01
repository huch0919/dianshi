package com.dianshi.identity.pii;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * pii_person 表 JDBC 仓储（ds_pii 库，经 piiJdbcTemplate 注入）。
 * 敏感字段经 {@link PiiCipherService} 加密落库、读出逐字段解密，业务表仅保留 person_ref 引用；
 * 时间统一以 UTC 字面量写入 DATETIME(3)。
 */
@Repository
public class PiiPersonRepository {

    private static final String INSERT_SQL = """
            INSERT INTO pii_person (person_ref, real_name_enc, id_card_enc, phone_enc, address_enc,
                                    key_version, minor_flag, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_BY_PERSON_REF_SQL = """
            SELECT person_ref, real_name_enc, id_card_enc, phone_enc, address_enc,
                   key_version, minor_flag, created_at
            FROM pii_person
            WHERE person_ref = ?
            """;

    private static final RowMapper<PiiPersonRecord> ROW_MAPPER = (rs, rowNum) -> new PiiPersonRecord(
            rs.getString("person_ref"),
            rs.getBytes("real_name_enc"),
            rs.getBytes("id_card_enc"),
            rs.getBytes("phone_enc"),
            rs.getBytes("address_enc"),
            rs.getInt("key_version"),
            rs.getBoolean("minor_flag"),
            toInstant(rs.getObject("created_at", LocalDateTime.class)));

    private final JdbcTemplate jdbcTemplate;
    private final PiiCipherService cipherService;

    public PiiPersonRepository(@Qualifier("piiJdbcTemplate") JdbcTemplate piiJdbcTemplate,
                               PiiCipherService cipherService) {
        this.jdbcTemplate = piiJdbcTemplate;
        this.cipherService = cipherService;
    }

    /** 插入密文记录；person_ref 重复抛 {@link ErrorCode#CONFLICT}。 */
    public void insert(PiiPersonRecord record) {
        Instant now = Instant.now();
        LocalDateTime utc = LocalDateTime.ofInstant(
                record.createdAt() != null ? record.createdAt() : now, ZoneOffset.UTC);
        try {
            jdbcTemplate.update(INSERT_SQL, ps -> {
                ps.setString(1, record.personRef());
                setBytes(ps, 2, record.realNameEnc());
                setBytes(ps, 3, record.idCardEnc());
                setBytes(ps, 4, record.phoneEnc());
                setBytes(ps, 5, record.addressEnc());
                ps.setInt(6, record.keyVersion());
                ps.setBoolean(7, record.minorFlag());
                ps.setObject(8, utc);
                ps.setObject(9, utc);
            });
        } catch (DuplicateKeyException e) {
            throw new BusinessException(ErrorCode.CONFLICT, "person_ref 已存在：" + record.personRef());
        }
    }

    /** 加密后落库（使用当前最大密钥版本）；可空明文（null/空串）落 NULL。 */
    public void encryptAndStore(String personRef, String realName, String idCard,
                                String phone, String address, boolean minorFlag) {
        insert(new PiiPersonRecord(
                personRef,
                cipherService.encrypt("real_name", realName),
                cipherService.encrypt("id_card", idCard),
                cipherService.encrypt("phone", phone),
                cipherService.encrypt("address", address),
                cipherService.currentKeyVersion(),
                minorFlag,
                null));
    }

    /** 按引用查询密文记录。 */
    public Optional<PiiPersonRecord> findByPersonRef(String personRef) {
        List<PiiPersonRecord> records = jdbcTemplate.query(SELECT_BY_PERSON_REF_SQL, ROW_MAPPER, personRef);
        return records.stream().findFirst();
    }

    /** 读出并逐字段解密；引用不存在抛 {@link ErrorCode#NOT_FOUND}。 */
    public PiiPersonDecrypted loadDecrypted(String personRef) {
        PiiPersonRecord record = findByPersonRef(personRef)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "PII 记录不存在：" + personRef));
        return new PiiPersonDecrypted(
                record.personRef(),
                cipherService.decrypt(record.realNameEnc()),
                cipherService.decrypt(record.idCardEnc()),
                cipherService.decrypt(record.phoneEnc()),
                cipherService.decrypt(record.addressEnc()),
                record.minorFlag());
    }

    private static void setBytes(PreparedStatement ps, int index, byte[] value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARBINARY);
        } else {
            ps.setBytes(index, value);
        }
    }

    private static Instant toInstant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC);
    }

    /** pii_person 行的明文视图（解密后）。 */
    public record PiiPersonDecrypted(
            String personRef,
            String realName,
            String idCard,
            String phone,
            String address,
            boolean minorFlag) {
    }
}
