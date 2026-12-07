package com.dianshi.ops.action;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * 运营处置动作仓储（T087）。
 */
public interface AccountActionRepository {

    AccountAction save(AccountAction action);

    Optional<AccountAction> findByActionNo(String actionNo);

    /** 复核结果落库（status/reviewer/reviewed_at），返回更新行数。 */
    int markReviewed(String actionNo, AccountAction.Status status, long reviewerId, Instant reviewedAt);

    /** 已生效且需要落到索引/退款的处置单（APPROVED 的 FREEZE/REMOVE），供兜底任务重放（T089）。 */
    List<AccountAction> findActiveEnforcements();
}
