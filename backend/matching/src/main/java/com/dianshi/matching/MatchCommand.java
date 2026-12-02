package com.dianshi.matching;

import java.util.List;
import java.util.Map;

/**
 * 匹配请求命令（契约 POST /v1/matches 请求体）。
 * <p>
 * willingToPayMore 为<b>刻意保留的未使用标记字段</b>：匹配排序不得被任何付费意愿
 * 影响（排序不可售卖），字段只用于回归验证（ScoreConsistencyTest 断言打分器对它
 * 零依赖），召回与打分链路不读取。
 */
public record MatchCommand(
        String demandNo,
        Integer limit,
        RelaxOverrides relaxOverrides,
        Boolean willingToPayMore) {

    /** limit 缺省 5，超出 3..5 收敛到边界（契约 minimum 3 / maximum 5）。 */
    public int effectiveLimit() {
        if (limit == null) {
            return 5;
        }
        return Math.max(3, Math.min(5, limit));
    }

    /**
     * 放宽条件覆盖：仅本次召回与打分（effectiveDemand）生效，绝不落库。
     */
    public record RelaxOverrides(
            Integer radiusMeters,
            List<Map<String, Object>> timeSlots,
            Long budgetMax,
            Boolean onlineOnly) {
    }
}
