package com.dianshi.demand.demand;

import java.util.List;

/**
 * 需求档案摘要（只读列表 GET /v1/demands 用）：家长端选择已建档的需求发起匹配。
 * 不含预算/时段等明细，避免列表响应过重。
 */
public record DemandSummary(
        String demandNo,
        String studentNo,
        String gradeBand,
        List<String> weakSubjects,
        String mode,
        int version,
        boolean minorFlag) {
}
