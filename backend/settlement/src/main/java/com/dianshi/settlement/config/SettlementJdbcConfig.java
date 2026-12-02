package com.dianshi.settlement.config;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * settlement 资金库事务装配：TransactionTemplate 绑定 ds_settlement 数据源
 * （托管入账「先台账后账户」的原子推进由它保证），与 domain 主库事务互不干扰。
 */
@Configuration
public class SettlementJdbcConfig {

    @Bean
    public PlatformTransactionManager settlementTransactionManager(
            @Qualifier("settlementDataSource") DataSource settlementDataSource) {
        return new DataSourceTransactionManager(settlementDataSource);
    }

    @Bean
    public TransactionTemplate settlementTransactionTemplate(
            @Qualifier("settlementTransactionManager") PlatformTransactionManager settlementTransactionManager) {
        return new TransactionTemplate(settlementTransactionManager);
    }
}
