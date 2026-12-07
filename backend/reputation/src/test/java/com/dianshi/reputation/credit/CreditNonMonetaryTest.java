package com.dianshi.reputation.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T107 负向守卫：「积分不可变现」（宪法 VI、FR-027、risk F9）。
 * <ul>
 *   <li>{@code credit_redemption} 表结构无 {@code amount/price/balance_money} 等金额列；</li>
 *   <li>{@code item_type} 仅三值白名单，注入 {@code CASH} 被数据库 CHECK 拒绝；</li>
 *   <li>Java 枚举 {@link CreditRedemption.ItemType} 恰为三值，无现金类取值；</li>
 *   <li>{@code backend/settlement} 对 {@code credit_*} 的引用数为 0。</li>
 * </ul>
 * 违反任一条（新增金额列 / 加入 CASH 类枚举 / settlement 引用积分表）本测试必失败。
 */
@Testcontainers
class CreditNonMonetaryTest {

    private static final List<String> FORBIDDEN_COLUMN_TOKENS =
            List.of("amount", "price", "money", "balance", "cash", "fee");

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("ds_domain")
            .withUsername("app_domain")
            .withPassword("app_domain_dev")
            .withCommand("--log-bin-trust-function-creators=1")
            .withUrlParam("connectionTimeZone", "UTC")
            .withUrlParam("forceConnectionTimeZoneToSession", "true");

    private static JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void migrate() {
        DataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .locations("filesystem:" + domainMigrationsDir())
                .load()
                .migrate();
        jdbcTemplate = new JdbcTemplate(dataSource);
    }

    @Test
    @DisplayName("credit_redemption 无任何金额类列（amount/price/money/balance/cash/fee）")
    void redemptionTableHasNoMonetaryColumns() {
        List<String> columns = jdbcTemplate.queryForList(
                "SELECT LOWER(COLUMN_NAME) FROM INFORMATION_SCHEMA.COLUMNS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'credit_redemption'",
                String.class);
        assertThat(columns).isNotEmpty();

        for (String column : columns) {
            for (String token : FORBIDDEN_COLUMN_TOKENS) {
                assertThat(column)
                        .as("credit_redemption 不得含金额类列：%s", column)
                        .doesNotContain(token);
            }
        }
    }

    @Test
    @DisplayName("item_type 白名单三值：数据库 CHECK 拒绝 CASH")
    void cashItemRejectedByCheckConstraint() {
        Integer inserted = jdbcTemplate.update("""
                INSERT INTO credit_redemption
                    (redemption_no, teacher_id, item_type, cost_points, benefit_value, effective_from)
                VALUES ('CR-OK', 1, 'EXPOSURE_QUOTA', 100, '20', '2026-06-15 00:00:00')
                """);
        assertThat(inserted).isEqualTo(1);

        assertThatThrownBy(() -> jdbcTemplate.update("""
                INSERT INTO credit_redemption
                    (redemption_no, teacher_id, item_type, cost_points, benefit_value, effective_from)
                VALUES ('CR-CASH', 1, 'CASH', 100, '100', '2026-06-15 00:00:00')
                """)).isInstanceOf(DataAccessException.class);
    }

    @Test
    @DisplayName("Java 权益枚举恰为三值，无现金类取值")
    void itemTypeEnumHasNoCashValues() {
        List<String> names = Arrays.stream(CreditRedemption.ItemType.values())
                .map(Enum::name)
                .toList();
        assertThat(names).containsExactlyInAnyOrder("EXPOSURE_QUOTA", "PRIORITY_BOOST", "FEE_TIER");
        for (String name : names) {
            assertThat(name.toLowerCase(Locale.ROOT)).doesNotContain("cash", "money");
        }
    }

    @Test
    @DisplayName("settlement 对 credit_* 的引用数为 0")
    void settlementDoesNotReferenceCreditTables() {
        Path settlementSrc = settlementSourceDir();
        long references;
        try (Stream<Path> files = Files.walk(settlementSrc)) {
            references = files.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".sql")
                            || p.toString().endsWith(".xml"))
                    .mapToLong(CreditNonMonetaryTest::countCreditRefs)
                    .sum();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        assertThat(references).as("settlement 不得引用 credit_event/credit_snapshot/credit_redemption").isZero();
    }

    private static long countCreditRefs(Path file) {
        try {
            String content = Files.readString(file);
            long count = 0;
            for (String table : List.of("credit_event", "credit_snapshot", "credit_redemption")) {
                int index = 0;
                while ((index = content.indexOf(table, index)) >= 0) {
                    count++;
                    index += table.length();
                }
            }
            return count;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static Path settlementSourceDir() {
        List<String> candidates = List.of(
                "../settlement/src",
                "settlement/src",
                "backend/settlement/src");
        return candidates.stream()
                .map(Path::of)
                .filter(Files::isDirectory)
                .findFirst()
                .map(p -> p.toAbsolutePath().normalize())
                .orElseThrow(() -> new IllegalStateException(
                        "未找到 backend/settlement/src，cwd=" + Path.of("").toAbsolutePath()));
    }

    /** db/domain 迁移位于 platform-bootstrap 模块源码目录（reputation 不依赖 bootstrap）。 */
    private static String domainMigrationsDir() {
        List<String> candidates = List.of(
                "../platform-bootstrap/src/main/resources/db/domain",
                "platform-bootstrap/src/main/resources/db/domain",
                "backend/platform-bootstrap/src/main/resources/db/domain");
        return candidates.stream()
                .filter(candidate -> Files.exists(Path.of(candidate, "V1__idempotency.sql")))
                .findFirst()
                .map(candidate -> Path.of(candidate).toAbsolutePath().normalize().toString())
                .orElseThrow(() -> new IllegalStateException(
                        "未找到 platform-bootstrap 的 db/domain 迁移目录，cwd=" + Path.of("").toAbsolutePath()));
    }
}
