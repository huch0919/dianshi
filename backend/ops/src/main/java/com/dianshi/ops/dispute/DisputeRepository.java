package com.dianshi.ops.dispute;

import java.time.Instant;
import java.util.List;

/**
 * 争议仓储（T085）。
 */
public interface DisputeRepository {

    /** 已过裁决截止且仍在等待裁决的争议。 */
    List<Dispute> findOverdue(Instant now);

    /** 超时自动裁决：置 DECIDED 并记录结果码，返回更新行数。 */
    int markTimedOut(String disputeNo, Instant decidedAt, String decisionCode);
}
