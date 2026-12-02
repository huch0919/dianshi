package com.dianshi.settlement;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;

/**
 * settlement 测试支撑：全模块共享一个 MySQL 8.0.36 Testcontainers 单例容器，
 * Flyway 应用 platform-bootstrap 的 db/settlement 迁移（settlement 不依赖 bootstrap，
 * 无 classpath 可走，采用 demand 模块同款 filesystem 定位），并提供验签与清库工具。
 */
public final class SettlementTestSupport {

    /** 与 EscrowSignatureVerifier 的 @Value 默认值一致。 */
    public static final String CALLBACK_SECRET = "dianshi-escrow-dev-secret-0123456789abcdef";

    private static MySQLContainer<?> MYSQL;

    private SettlementTestSupport() {
    }

    /** 单例容器（Testcontainers singleton container 模式）：首个用到的测试类拉起，同 JVM 内复用。 */
    public static synchronized MySQLContainer<?> mysql() {
        if (MYSQL == null) {
            MySQLContainer<?> container = new MySQLContainer<>("mysql:8.0.36")
                    .withDatabaseName("ds_settlement")
                    .withUsername("app_settlement")
                    .withPassword("app_settlement_dev")
                    .withUrlParam("connectionTimeZone", "UTC")
                    .withUrlParam("forceConnectionTimeZoneToSession", "true");
            container.start();
            MYSQL = container;
        }
        return MYSQL;
    }

    public static JdbcTemplate jdbcTemplate() {
        MySQLContainer<?> mysql = mysql();
        DataSource dataSource = new DriverManagerDataSource(
                mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword());
        return new JdbcTemplate(dataSource);
    }

    /** Flyway 应用 db/settlement 迁移（V0 基线 + V1 核心表）。 */
    public static void runSettlementMigrations(JdbcTemplate jdbcTemplate) {
        org.flywaydb.core.Flyway.configure()
                .dataSource(jdbcTemplate.getDataSource())
                .locations("filesystem:" + settlementMigrationsDir())
                .load()
                .migrate();
    }

    /** 资金业务表清库（outbox_message 由各测试自行清理，避免共享容器串数据）。 */
    public static void cleanFundsTables(JdbcTemplate jdbcTemplate) {
        jdbcTemplate.update("DELETE FROM escrow_callback");
        jdbcTemplate.update("DELETE FROM refund_record");
        jdbcTemplate.update("DELETE FROM settlement_ledger");
        jdbcTemplate.update("DELETE FROM escrow_account");
    }

    /** 按契约签名格式生成 X-Escrow-Signature：t=<unix秒>,n=<nonce>,v1=<hex(hmac_sha256(secret, t.n.rawBody))>。 */
    public static String signature(long timestampSeconds, String nonce, String rawBody) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(CALLBACK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal((timestampSeconds + "." + nonce + "." + rawBody)
                    .getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return "t=" + timestampSeconds + ",n=" + nonce + ",v1=" + hex;
        } catch (Exception ex) {
            throw new IllegalStateException("测试签名生成失败", ex);
        }
    }

    /**
     * db/settlement 迁移位于 platform-bootstrap 源码目录（settlement 不依赖 bootstrap，
     * 无法走 classpath），以相对工作目录定位；surefire 工作目录为 settlement 模块根。
     */
    private static String settlementMigrationsDir() {
        List<String> candidates = List.of(
                "../platform-bootstrap/src/main/resources/db/settlement",
                "platform-bootstrap/src/main/resources/db/settlement",
                "backend/platform-bootstrap/src/main/resources/db/settlement");
        return candidates.stream()
                .filter(candidate -> Files.exists(Path.of(candidate, "V1__settlement_core.sql")))
                .findFirst()
                .map(candidate -> Path.of(candidate).toAbsolutePath().normalize().toString())
                .orElseThrow(() -> new IllegalStateException(
                        "未找到 platform-bootstrap 的 db/settlement 迁移目录，cwd=" + Path.of("").toAbsolutePath()));
    }
}
