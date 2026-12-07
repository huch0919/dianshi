package com.dianshi.ops.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T089 验收：冻结即时从推荐索引移除（兜底任务保证 1 分钟内零命中），
 * 在途课时包按未消课部分进入退款流程；降权不触发退款。
 */
class AccountActionServiceTest {

    @Test
    @DisplayName("冻结生效：索引移除（检索零命中）+ 在途课时包进入退款")
    void freezeRemovesFromIndexAndRefunds() {
        FakeIndex index = new FakeIndex("T001", "T002");
        InFlightRefundPort refund = mock(InFlightRefundPort.class);
        when(refund.refundUnconsumedPackages("T001")).thenReturn(2);
        AccountActionService service = new AccountActionService(
                new StubRepository(List.of()), index, refund);

        service.apply("T001", AccountAction.ActionType.FREEZE);

        assertThat(index.hits("T001")).isFalse();
        assertThat(index.contains("T002")).isTrue();
        verify(refund).refundUnconsumedPackages("T001");
    }

    @Test
    @DisplayName("兜底任务：已生效冻结/清退在 1 分钟内重放索引移除与退款")
    void enforcementJobReplaysApprovedActions() {
        AccountAction approvedFreeze = new AccountAction(1L, "ACT1", "T003",
                AccountAction.ActionType.FREEZE, AccountAction.Status.APPROVED, "风险账号",
                100L, 200L, Instant.parse("2026-12-07T00:00:00Z"), Instant.parse("2026-12-07T00:01:00Z"));
        AccountAction pendingRemove = new AccountAction(2L, "ACT2", "T004",
                AccountAction.ActionType.REMOVE, AccountAction.Status.PENDING_REVIEW, "待复核",
                100L, null, Instant.parse("2026-12-07T00:02:00Z"), null);
        FakeIndex index = new FakeIndex("T003", "T004");
        InFlightRefundPort refund = mock(InFlightRefundPort.class);
        AccountActionService service = new AccountActionService(
                new StubRepository(List.of(approvedFreeze, pendingRemove)), index, refund);

        int handled = service.enforce();

        assertThat(handled).isEqualTo(1);
        assertThat(index.hits("T003")).isFalse();
        // 未复核的处置单不生效
        assertThat(index.contains("T004")).isTrue();
        verify(refund).refundUnconsumedPackages("T003");
        verify(refund, never()).refundUnconsumedPackages("T004");
    }

    @Test
    @DisplayName("降权：仅降低排序权重，不触发退款")
    void downweightDoesNotRefund() {
        FakeIndex index = new FakeIndex("T005");
        InFlightRefundPort refund = mock(InFlightRefundPort.class);
        AccountActionService service = new AccountActionService(
                new StubRepository(List.of()), index, refund);

        service.apply("T005", AccountAction.ActionType.DOWNWEIGHT);

        assertThat(index.downweighted).containsExactly("T005");
        assertThat(index.contains("T005")).isTrue();
        verify(refund, never()).refundUnconsumedPackages(anyString());
    }

    /** 简化索引：只关心是否可被检索到。 */
    private static final class FakeIndex implements TeacherSearchAdminPort {
        private final Set<String> indexed = new HashSet<>();
        private final List<String> downweighted = new ArrayList<>();

        FakeIndex(String... teacherNos) {
            indexed.addAll(List.of(teacherNos));
        }

        @Override
        public void removeFromIndex(String teacherNo) {
            indexed.remove(teacherNo);
        }

        @Override
        public void applyDownweight(String teacherNo) {
            downweighted.add(teacherNo);
        }

        boolean contains(String teacherNo) {
            return indexed.contains(teacherNo);
        }

        /** 检索命中判定。 */
        boolean hits(String teacherNo) {
            return indexed.contains(teacherNo);
        }
    }

    /** 只读的处置单仓储桩。 */
    private static final class StubRepository implements AccountActionRepository {
        private final List<AccountAction> actions;

        StubRepository(List<AccountAction> actions) {
            this.actions = actions;
        }

        @Override
        public AccountAction save(AccountAction action) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<AccountAction> findByActionNo(String actionNo) {
            return actions.stream().filter(a -> a.actionNo().equals(actionNo)).findFirst();
        }

        @Override
        public int markReviewed(String actionNo, AccountAction.Status status, long reviewerId,
                                Instant reviewedAt) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<AccountAction> findActiveEnforcements() {
            return actions.stream()
                    .filter(a -> a.status() == AccountAction.Status.APPROVED)
                    .filter(a -> a.actionType().requiresDualReview())
                    .toList();
        }
    }
}
