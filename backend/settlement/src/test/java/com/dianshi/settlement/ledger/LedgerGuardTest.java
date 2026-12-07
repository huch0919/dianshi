package com.dianshi.settlement.ledger;

import java.time.Instant;

import com.dianshi.common.error.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T053：台账终态约束守卫用例——课次级流水必须带 lesson_no（配合 uk_lesson_entry 一节一课一条）、
 * 托管入账仅 party=ESCROW/direction=1、退款出账仅 direction=-1、金额恒正。
 */
class LedgerGuardTest {

    private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");

    @Test
    void validEntriesPass() {
        assertThatCode(() -> {
            LedgerGuard.assertEntry(new LedgerEntry("LG1", "O1", null, "ESCROW_IN", 1, 10000,
                    null, "ESCROW", "TXN1", "O1:ESCROW:TXN1", NOW));
            LedgerGuard.assertEntry(new LedgerEntry("LG2", "O1", "L1", "LESSON_SETTLE", 1, 9400,
                    1200, "TEACHER", null, "O1:settle:L1", NOW));
            LedgerGuard.assertEntry(new LedgerEntry("LG3", "O1", "L1", "PLATFORM_FEE", 1, 600,
                    1200, "PLATFORM", null, "O1:fee:L1", NOW));
            LedgerGuard.assertEntry(new LedgerEntry("LG4", "O1", null, "REFUND_OUT", -1, 5000,
                    null, "GUARDIAN", "TXN2", "O1:refund", NOW));
        }).doesNotThrowAnyException();
    }

    @Test
    void lessonLevelEntriesRequireLessonNo() {
        assertThatThrownBy(() -> LedgerGuard.assertEntry(new LedgerEntry(
                "LG1", "O1", null, "LESSON_SETTLE", 1, 9400, 1200, "TEACHER", null, "k1", NOW)))
                .as("一课一条结算流水必须携带 lesson_no（uk_lesson_entry 生效前提）")
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> LedgerGuard.assertEntry(new LedgerEntry(
                "LG2", "O1", " ", "PLATFORM_FEE", 1, 600, 1200, "PLATFORM", null, "k2", NOW)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void escrowInAndPartiesAreLocked() {
        assertThatThrownBy(() -> LedgerGuard.assertEntry(new LedgerEntry(
                "LG1", "O1", null, "ESCROW_IN", 1, 10000, null, "PLATFORM", "TXN1", "k1", NOW)))
                .as("平台账户不得出现托管入账")
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> LedgerGuard.assertEntry(new LedgerEntry(
                "LG2", "O1", "L1", "LESSON_SETTLE", 1, 9400, 1200, "PLATFORM", null, "k2", NOW)))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void nonPositiveAmountAndWrongDirectionAreRejected() {
        assertThatThrownBy(() -> LedgerGuard.assertEntry(new LedgerEntry(
                "LG1", "O1", "L1", "LESSON_SETTLE", 1, 0, 1200, "TEACHER", null, "k1", NOW)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> LedgerGuard.assertEntry(new LedgerEntry(
                "LG2", "O1", null, "REFUND_OUT", 1, 5000, null, "GUARDIAN", "TXN2", "k2", NOW)))
                .as("退款出账方向必须为 -1")
                .isInstanceOf(BusinessException.class);
    }
}
