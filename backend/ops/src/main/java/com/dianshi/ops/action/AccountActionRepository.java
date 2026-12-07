package com.dianshi.ops.action;

import java.time.Instant;
import java.util.Optional;

/**
 * 运营处置动作仓储（T087）。
 */
public interface AccountActionRepository {

    AccountAction save(AccountAction action);

    Optional<AccountAction> findByActionNo(String actionNo);

    /** 复核结果落库（status/reviewer/reviewed_at），返回更新行数。 */
    int markReviewed(String actionNo, AccountAction.Status status, long reviewerId, Instant reviewedAt);
}
