package com.dianshi.matching.recall;

/**
 * 召回统计（T110 输入）：total 为全部召回过滤条件的命中数；
 * eliminatedByX = 「去掉 X 条件后的命中数 − 全条件命中数」，即仅被 X 条件淘汰的教师数
 * （放宽该条件预计可新增的候选数）。
 */
public record RecallStats(
        long total,
        long eliminatedByGrade,
        long eliminatedBySubject,
        long eliminatedByBudget,
        long eliminatedByOnline,
        long eliminatedByDistance) {

    public static RecallStats empty() {
        return new RecallStats(0, 0, 0, 0, 0, 0);
    }
}
