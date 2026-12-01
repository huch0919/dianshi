package com.dianshi.bootstrap;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CI 专用 Flyway 基线校验：三个库各自完成迁移并留下 flyway_schema_history 记录。
 * 仅当 CI 显式注入 CI_DB_HOST 时执行；本地无 MySQL 时跳过，避免打断离线构建。
 */
@EnabledIfEnvironmentVariable(named = "CI_DB_HOST", matches = ".+")
class FlywayBaselineTest {

    private static final String HOST = System.getenv("CI_DB_HOST");

    @Test
    void threeDatabasesKeepBaselineHistory() {
        assertHistory("ds_domain", "app_domain", "app_domain_dev", "classpath:db/domain");
        assertHistory("ds_settlement", "app_settlement", "app_settlement_dev", "classpath:db/settlement");
        assertHistory("ds_pii", "app_pii", "app_pii_dev", "classpath:db/pii");
    }

    private void assertHistory(String database, String user, String password, String location) {
        Flyway flyway = Flyway.configure()
                .dataSource("jdbc:mysql://" + HOST + ":3306/" + database + "?useSSL=false&allowPublicKeyRetrieval=true",
                        user, password)
                .locations(location)
                .baselineOnMigrate(true)
                .load();
        flyway.migrate();
        assertThat(flyway.info().applied())
                .as("%s 基线记录", database)
                .isNotEmpty();
    }
}
