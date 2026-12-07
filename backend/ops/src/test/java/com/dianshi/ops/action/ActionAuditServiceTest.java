package com.dianshi.ops.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * T087 验收：单账号提交冻结不生效（进入待复核），换另一账号复核通过后才生效，且
 * {@code audit_log} 共追加两条记录（提交 + 复核）；处置理由必填。
 */
class ActionAuditServiceTest {

    private static final long REQUESTER = 100L;
    private static final long REVIEWER = 200L;

    @Test
    @DisplayName("单账号提交冻结：进入待复核、账号状态不变（不生效）")
    void singleActorFreezeDoesNotTakeEffect() {
        Fixture f = new Fixture();

        AccountAction submitted = f.service.submit(
                "T001", AccountAction.ActionType.FREEZE, "多次骚扰家长", REQUESTER);

        assertThat(submitted.status()).isEqualTo(AccountAction.Status.PENDING_REVIEW);
        assertThat(submitted.reviewerId()).isNull();
        assertThat(f.repository.actions).hasSize(1);
        verify(f.statePort, never()).apply(anyString(), any());
        // 提交仅一条审计
        verify(f.audit).append(eq(REQUESTER), eq("OPS"), eq("OPS_ACTION_SUBMITTED"),
                eq("T001"), isNull(), anyString(), anyString());
        verify(f.audit, never()).append(any(), eq("OPS"), eq("OPS_ACTION_APPROVED"),
                anyString(), any(), anyString(), anyString());
    }

    @Test
    @DisplayName("双人后成功：复核通过才生效，且 audit_log 共两条记录")
    void dualReviewApprovesAndWritesTwoAudits() {
        Fixture f = new Fixture();
        AccountAction submitted = f.service.submit(
                "T002", AccountAction.ActionType.FREEZE, "多次骚扰家长", REQUESTER);

        // 提交人不能自己复核
        assertThatThrownBy(() -> f.service.review(submitted.actionNo(), REQUESTER, true))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);
        verify(f.statePort, never()).apply(anyString(), any());

        AccountAction reviewed = f.service.review(submitted.actionNo(), REVIEWER, true);

        assertThat(reviewed.status()).isEqualTo(AccountAction.Status.APPROVED);
        assertThat(reviewed.reviewerId()).isEqualTo(REVIEWER);
        assertThat(f.repository.findByActionNo(submitted.actionNo()).orElseThrow().status())
                .isEqualTo(AccountAction.Status.APPROVED);
        verify(f.statePort, times(1)).apply("T002", AccountAction.ActionType.FREEZE);
        // 提交 + 复核，恰好两条
        verify(f.audit).append(eq(REQUESTER), eq("OPS"), eq("OPS_ACTION_SUBMITTED"),
                eq("T002"), isNull(), anyString(), anyString());
        verify(f.audit).append(eq(REVIEWER), eq("OPS"), eq("OPS_ACTION_APPROVED"),
                eq("T002"), isNull(), anyString(), anyString());
        verify(f.audit, times(2)).append(any(), eq("OPS"), anyString(),
                eq("T002"), isNull(), anyString(), anyString());
    }

    @Test
    @DisplayName("复核驳回：不生效，状态 REJECTED")
    void reviewRejectsWithoutApplying() {
        Fixture f = new Fixture();
        AccountAction submitted = f.service.submit(
                "T003", AccountAction.ActionType.REMOVE, "资质造假", REQUESTER);

        AccountAction reviewed = f.service.review(submitted.actionNo(), REVIEWER, false);

        assertThat(reviewed.status()).isEqualTo(AccountAction.Status.REJECTED);
        verify(f.statePort, never()).apply(anyString(), any());
    }

    @Test
    @DisplayName("降权无需双人复核：提交即生效")
    void downweightTakesEffectImmediately() {
        Fixture f = new Fixture();

        AccountAction action = f.service.submit(
                "T004", AccountAction.ActionType.DOWNWEIGHT, "评价异常集中", REQUESTER);

        assertThat(action.status()).isEqualTo(AccountAction.Status.APPROVED);
        verify(f.statePort).apply("T004", AccountAction.ActionType.DOWNWEIGHT);
    }

    @Test
    @DisplayName("处置理由必填：为空返回 40000")
    void reasonRequired() {
        Fixture f = new Fixture();

        assertThatThrownBy(() -> f.service.submit("T005", AccountAction.ActionType.FREEZE, "  ", REQUESTER))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.BAD_REQUEST);
        assertThat(f.repository.actions).isEmpty();
    }

    /** 测试夹具：内存仓储 + mock 审计与状态端口。 */
    private static final class Fixture {
        final InMemoryAccountActionRepository repository = new InMemoryAccountActionRepository();
        final AccountStatePort statePort = mock(AccountStatePort.class);
        final AuditLogWriter audit = mock(AuditLogWriter.class);
        final ActionAuditService service =
                new ActionAuditService(repository, statePort, audit, new ObjectMapper());
    }

    /** 内存处置动作仓储。 */
    private static final class InMemoryAccountActionRepository implements AccountActionRepository {
        private final List<AccountAction> actions = new ArrayList<>();
        private long seq = 0;

        @Override
        public AccountAction save(AccountAction action) {
            AccountAction stored = new AccountAction(++seq, action.actionNo(), action.targetNo(),
                    action.actionType(), action.status(), action.reason(), action.requesterId(),
                    action.reviewerId(), action.createdAt(), action.reviewedAt());
            actions.add(stored);
            return stored;
        }

        @Override
        public Optional<AccountAction> findByActionNo(String actionNo) {
            return actions.stream().filter(a -> a.actionNo().equals(actionNo)).findFirst();
        }

        @Override
        public int markReviewed(String actionNo, AccountAction.Status status, long reviewerId,
                                Instant reviewedAt) {
            for (int i = 0; i < actions.size(); i++) {
                AccountAction a = actions.get(i);
                if (a.actionNo().equals(actionNo)) {
                    actions.set(i, new AccountAction(a.id(), a.actionNo(), a.targetNo(),
                            a.actionType(), status, a.reason(), a.requesterId(), reviewerId,
                            a.createdAt(), reviewedAt));
                    return 1;
                }
            }
            return 0;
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
