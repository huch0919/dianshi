package com.dianshi.settlement.escrow;

import java.util.List;

import com.dianshi.settlement.SettlementTestSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T048 escrow_account 仓储验收：uk_order_no 幂等建账返回同 id；
 * balance = total_in - total_settled - total_refunded 且 balance >= 0 的 CHECK 约束生效
 * （用原生 SQL 直改触发拒绝）；applyDeposit 原子加账。
 */
class EscrowAccountRepositoryTest {

    private static JdbcTemplate jdbcTemplate;
    private static EscrowAccountRepository accountRepository;

    @BeforeAll
    static void bootstrapContainerAndWireRepository() {
        jdbcTemplate = SettlementTestSupport.jdbcTemplate();
        SettlementTestSupport.runSettlementMigrations(jdbcTemplate);
        accountRepository = new EscrowAccountRepository(jdbcTemplate);
    }

    @BeforeEach
    void cleanTables() {
        SettlementTestSupport.cleanFundsTables(jdbcTemplate);
    }

    @Test
    void duplicateOrderNoInsertReturnsSameAccountId() {
        long firstId = accountRepository.insertReturningId("ORD-IDEM-1", 30000);
        long secondId = accountRepository.insertReturningId("ORD-IDEM-1", 30000);

        assertThat(firstId).isPositive();
        assertThat(secondId).as("幂等建账返回既有账户 id").isEqualTo(firstId);
        Integer rows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM escrow_account WHERE order_no = 'ORD-IDEM-1'", Integer.class);
        assertThat(rows).isEqualTo(1);
    }

    @Test
    void balanceCheckConstraintRejectsInconsistentRawUpdate() {
        accountRepository.insertReturningId("ORD-CHK-1", 10000);
        long id = jdbcTemplate.queryForObject(
                "SELECT id FROM escrow_account WHERE order_no = 'ORD-CHK-1'", Long.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE escrow_account SET balance = balance + 4000 WHERE id = ?", id))
                .as("只加余额不加入账，balance = total_in - settled - refunded 被破坏，必须被拒绝")
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE escrow_account SET total_in = total_in - 1 WHERE id = ?", id))
                .as("balance 被扣成负数，必须被拒绝")
                .isInstanceOf(DataAccessException.class);

        EscrowAccount unchanged = accountRepository.findByOrderNo("ORD-CHK-1").orElseThrow();
        assertThat(unchanged.balance()).isZero();
        assertThat(unchanged.totalIn()).isZero();
    }

    @Test
    void balanceConstraintDeclaredInSchema() {
        List<String> constraintNames = jdbcTemplate.queryForList(
                "SELECT constraint_name FROM information_schema.TABLE_CONSTRAINTS "
                        + "WHERE table_schema = DATABASE() AND table_name = 'escrow_account' "
                        + "AND constraint_type = 'CHECK'", String.class);
        assertThat(constraintNames)
                .as("escrow_account 必须声明 chk_escrow_balance CHECK 约束")
                .contains("chk_escrow_balance");
    }

    @Test
    void applyDepositAtomicallyAddsTotalInAndBalance() {
        accountRepository.insertReturningId("ORD-DEP-1", 15000);

        int updated = accountRepository.applyDeposit("ORD-DEP-1", 15000);
        assertThat(updated).isEqualTo(1);

        EscrowAccount account = accountRepository.findByOrderNo("ORD-DEP-1").orElseThrow();
        assertThat(account.totalIn()).isEqualTo(15000);
        assertThat(account.balance()).isEqualTo(15000);

        // 未建账订单 → 0 行
        assertThat(accountRepository.applyDeposit("ORD-MISSING", 15000)).isZero();
    }
}
