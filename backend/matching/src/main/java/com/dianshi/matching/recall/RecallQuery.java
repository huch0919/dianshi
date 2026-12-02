package com.dianshi.matching.recall;

import java.util.List;

/**
 * 召回查询条件（T033）：由应用层按 relaxOverrides 派生的有效需求编译而来。
 * locationHint 为需求侧地点提示——可解析为 "纬度,经度" 数字对时启用 ES 地理召回，
 * 否则（如 LOC- 引用串）跳过地理过滤。
 */
public record RecallQuery(
        String gradeBand,
        List<String> weakSubjects,
        String mode,
        long budgetMin,
        long budgetMax,
        Integer radiusMeters,
        String locationHint) {

    public boolean onlineMode() {
        return "ONLINE".equals(mode);
    }

    public boolean offlineMode() {
        return "OFFLINE".equals(mode);
    }
}
