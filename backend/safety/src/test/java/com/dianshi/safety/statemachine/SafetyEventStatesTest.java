package com.dianshi.safety.statemachine;

import java.time.Instant;

import com.dianshi.common.error.IllegalStateTransitionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T074 验收：状态机主链路合法、CLOSED 为终态不可再通知、每次迁移留时间戳。
 */
class SafetyEventStatesTest {

    private static final Instant AT = Instant.parse("2026-12-07T10:00:00Z");

    @Test
    @DisplayName("主链路 TRIGGERED → NOTIFIED → HANDLING → CLOSED 合法")
    void happyPath() {
        SafetyEventStates TRIGGERED = SafetyEventStates.TRIGGERED;
        SafetyEventStates NOTIFIED = SafetyEventStates.NOTIFIED;
        SafetyEventStates HANDLING = SafetyEventStates.HANDLING;
        SafetyEventStates CLOSED = SafetyEventStates.CLOSED;

        SafetyEventStates.assertTransition(TRIGGERED, NOTIFIED);
        SafetyEventStates.assertTransition(NOTIFIED, HANDLING);
        SafetyEventStates.assertTransition(HANDLING, CLOSED);
    }

    @Test
    @DisplayName("CLOSED 后不可再触发通知（任何出边非法）")
    void closedCannotNotify() {
        assertThat(SafetyEventStates.CLOSED.isTerminal()).isTrue();
        assertThat(SafetyEventStates.CLOSED.canNotify()).isFalse();
        for (SafetyEventStates target : SafetyEventStates.values()) {
            assertThatThrownBy(() -> SafetyEventStates.assertTransition(SafetyEventStates.CLOSED, target))
                    .isInstanceOf(IllegalStateTransitionException.class);
        }
    }

    @Test
    @DisplayName("每次迁移产出带时间戳的迁移记录")
    void migrationCarriesTimestamp() {
        SafetyEventStates.StateChange change =
                SafetyEventStates.TRIGGERED.migrateTo(SafetyEventStates.NOTIFIED, AT);

        assertThat(change.from()).isEqualTo(SafetyEventStates.TRIGGERED);
        assertThat(change.to()).isEqualTo(SafetyEventStates.NOTIFIED);
        assertThat(change.occurredAt()).isEqualTo(AT);
    }

    @Test
    @DisplayName("跨级或回退迁移被拒绝；时间戳为空被拒绝")
    void illegalTransitionRejected() {
        assertThatThrownBy(() -> SafetyEventStates.TRIGGERED.migrateTo(SafetyEventStates.HANDLING, AT))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> SafetyEventStates.CLOSED.migrateTo(SafetyEventStates.TRIGGERED, AT))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> SafetyEventStates.TRIGGERED.migrateTo(SafetyEventStates.NOTIFIED, null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
