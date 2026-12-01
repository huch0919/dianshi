package com.dianshi.identity.pii;

import java.nio.charset.StandardCharsets;

import javax.sql.DataSource;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * pii_person 仓储集成测试：Testcontainers MySQL 8.0.36 + Flyway（classpath:db/pii），
 * 验证密文落库不含明文、解密还原与 person_ref 唯一约束。
 */
@Testcontainers
class PiiPersonRepositoryIT {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_pii")
            .withUsername("app_pii")
            .withPassword("app_pii_dev");

    private static JdbcTemplate jdbcTemplate;
    private PiiPersonRepository repository;

    @BeforeAll
    static void migrateSchema() {
        Flyway.configure()
                .dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/pii")
                .baselineOnMigrate(true)
                .load()
                .migrate();
        DataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        jdbcTemplate = new JdbcTemplate(dataSource);
    }

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM pii_person");
        repository = new PiiPersonRepository(jdbcTemplate, new PiiCipherService());
    }

    @Test
    void rawStorageContainsOnlyCiphertext() {
        String phone = "13800138000";
        repository.encryptAndStore("PSN_IT_0001", "张三", "110101199003078515",
                phone, "北京市朝阳区幸福路12号", false);

        byte[] phoneEnc = rawEnc("phone_enc", "PSN_IT_0001");
        byte[] nameEnc = rawEnc("real_name_enc", "PSN_IT_0001");
        Integer keyVersion = jdbcTemplate.queryForObject(
                "SELECT key_version FROM pii_person WHERE person_ref = ?", Integer.class, "PSN_IT_0001");

        assertThat(keyVersion).isEqualTo(new PiiCipherService().currentKeyVersion());
        assertThat(phoneEnc).isNotNull();
        assertThat(phoneEnc.length).isGreaterThan(phone.getBytes(StandardCharsets.UTF_8).length);
        assertThat(containsUtf8(phoneEnc, phone)).isFalse();
        assertThat(containsUtf8(nameEnc, "张三")).isFalse();
    }

    @Test
    void loadDecryptedRestoresOriginalFields() {
        repository.encryptAndStore("PSN_IT_0002", "李四", "110101198512096621",
                "13900139000", "上海市浦东新区世纪大道100号", true);

        PiiPersonRecord stored = repository.findByPersonRef("PSN_IT_0002").orElseThrow();
        assertThat(stored.keyVersion()).isEqualTo(1);
        assertThat(stored.minorFlag()).isTrue();
        assertThat(stored.phoneEnc()).isNotNull();
        assertThat(stored.createdAt()).isNotNull();

        PiiPersonRepository.PiiPersonDecrypted decrypted = repository.loadDecrypted("PSN_IT_0002");
        assertThat(decrypted.personRef()).isEqualTo("PSN_IT_0002");
        assertThat(decrypted.realName()).isEqualTo("李四");
        assertThat(decrypted.idCard()).isEqualTo("110101198512096621");
        assertThat(decrypted.phone()).isEqualTo("13900139000");
        assertThat(decrypted.address()).isEqualTo("上海市浦东新区世纪大道100号");
        assertThat(decrypted.minorFlag()).isTrue();
    }

    @Test
    void duplicatePersonRefRejectedAsConflict() {
        repository.encryptAndStore("PSN_IT_0003", "王五", null, "13700137000", null, false);

        assertThatThrownBy(() -> repository.encryptAndStore("PSN_IT_0003", "王五", null, "13700137000", null, false))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test
    void loadDecryptedMissingRefThrowsNotFound() {
        assertThatThrownBy(() -> repository.loadDecrypted("PSN_MISSING"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    private byte[] rawEnc(String column, String personRef) {
        return jdbcTemplate.queryForObject(
                "SELECT " + column + " FROM pii_person WHERE person_ref = ?", byte[].class, personRef);
    }

    /** 在密文字节中查找明文 UTF-8 字节序列。 */
    private static boolean containsUtf8(byte[] haystack, String needle) {
        byte[] pattern = needle.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i + pattern.length <= haystack.length; i++) {
            boolean matched = true;
            for (int j = 0; j < pattern.length; j++) {
                if (haystack[i + j] != pattern[j]) {
                    matched = false;
                    break;
                }
            }
            if (matched) {
                return true;
            }
        }
        return false;
    }
}
