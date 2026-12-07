package com.dianshi.ops.dispute;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.common.error.IllegalStateTransitionException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * T085 验收：{@code decide_deadline} 逾期后自动按「退款家长、教师不结算」处理并留痕。
 */
class DisputeTimeoutJobTest {

    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");

    @Test
    @DisplayName("逾期争议自动裁决：退款家长 + 教师不结算 + 落状态 + 审计留痕")
    void overdueDisputeAutoRefunded() {
        InMemoryDisputeRepository repository = new InMemoryDisputeRepository();
        repository.disputes.add(new Dispute(1L, "D001", "O001", DisputeStateMachine.EVIDENCE,
                NOW.minusSeconds(60), null));
        DisputeSettlementPort settlement = mock(DisputeSettlementPort.class);
        AuditLogWriter audit = mock(AuditLogWriter.class);
        DisputeTimeoutJob job = new DisputeTimeoutJob(repository, settlement, audit, new ObjectMapper());

        int decided = job.run(NOW);

        assertThat(decided).isEqualTo(1);
        verify(settlement).refundGuardian("D001", "O001");
        verify(settlement).skipTeacherSettlement("D001", "O001");
        assertThat(repository.disputes.get(0).status()).isEqualTo(DisputeStateMachine.DECIDED);
        assertThat(repository.disputes.get(0).decisionCode())
                .isEqualTo(DisputeTimeoutJob.DECISION_TIMEOUT_REFUND_GUARDIAN);
        verify(audit).append(eq(0L), eq("SYSTEM"), eq("DISPUTE_TIMEOUT_DECIDED"),
                eq("D001"), isNull(), anyString(), anyString());
    }

    @Test
    @DisplayName("未逾期争议不处理")
    void notOverdueSkipped() {
        InMemoryDisputeRepository repository = new InMemoryDisputeRepository();
        repository.disputes.add(new Dispute(1L, "D002", "O002", DisputeStateMachine.OPEN,
                NOW.plusSeconds(3600), null));
        DisputeSettlementPort settlement = mock(DisputeSettlementPort.class);
        DisputeTimeoutJob job = new DisputeTimeoutJob(repository, settlement,
                mock(AuditLogWriter.class), new ObjectMapper());

        assertThat(job.run(NOW)).isZero();
        verify(settlement, never()).refundGuardian(anyString(), anyString());
    }

    @Test
    @DisplayName("状态机：OPEN→EVIDENCE→DECIDING→DECIDED→CLOSED 合法，跨级与终态出边拒绝")
    void stateMachineTransitions() {
        DisputeStateMachine.assertTransition(DisputeStateMachine.OPEN, DisputeStateMachine.EVIDENCE);
        DisputeStateMachine.assertTransition(DisputeStateMachine.EVIDENCE, DisputeStateMachine.DECIDING);
        DisputeStateMachine.assertTransition(DisputeStateMachine.DECIDING, DisputeStateMachine.DECIDED);
        DisputeStateMachine.assertTransition(DisputeStateMachine.DECIDED, DisputeStateMachine.CLOSED);

        assertThatThrownBy(() -> DisputeStateMachine.assertTransition(
                DisputeStateMachine.OPEN, DisputeStateMachine.DECIDING))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> DisputeStateMachine.assertTransition(
                DisputeStateMachine.CLOSED, DisputeStateMachine.OPEN))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThat(DisputeStateMachine.CLOSED.isTerminal()).isTrue();
    }

    @Test
    @DisplayName("裁决截止 = 7 个工作日（跳过周末）")
    void deadlineSkipsWeekends() {
        // 2026-12-04 为周五；+7 个工作日 = 2026-12-15（周二）
        Instant friday = Instant.parse("2026-12-04T10:00:00Z");
        assertThat(DisputeStateMachine.decideDeadline(friday))
                .isEqualTo(Instant.parse("2026-12-15T00:00:00Z"));
    }

    /** 内存争议仓储。 */
    private static final class InMemoryDisputeRepository implements DisputeRepository {
        private final List<Dispute> disputes = new ArrayList<>();

        @Override
        public List<Dispute> findOverdue(Instant now) {
            return disputes.stream()
                    .filter(d -> d.status().awaitingDecision())
                    .filter(d -> d.decideDeadline().isBefore(now))
                    .toList();
        }

        @Override
        public int markTimedOut(String disputeNo, Instant decidedAt, String decisionCode) {
            for (int i = 0; i < disputes.size(); i++) {
                Dispute d = disputes.get(i);
                if (d.disputeNo().equals(disputeNo)) {
                    disputes.set(i, new Dispute(d.id(), d.disputeNo(), d.orderNo(),
                            DisputeStateMachine.DECIDED, d.decideDeadline(), decisionCode));
                    return 1;
                }
            }
            return 0;
        }
    }
}
