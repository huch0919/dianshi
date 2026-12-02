package com.dianshi.matching.relax;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.common.error.DetailBusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.matching.EffectiveDemand;
import com.dianshi.matching.recall.RecallStats;

/**
 * 放宽建议顾问（T110）：候选不足 {@link #MIN_CANDIDATES} 位时产出 insufficientReason
 * 与 relaxable 列表（各 code 的 currentValue/suggestedValue 基于 effectiveDemand 当前值：
 * DISTANCE=半径扩到 3 倍 / TIME=放宽到全周 08:00-21:00 / STYLE=清空风格交集约束 /
 * BUDGET=budgetMax×1.5 / ONLINE=允许线上），并以
 * {@link DetailBusinessException}(INSUFFICIENT_TEACHERS, HTTP 409) 抛出，
 * details 平铺 {insufficientReason, relaxable}。候选 ≥ 3 位时不做任何建议。
 */
public final class RelaxationAdvisor {

    /** 契约要求：候选不足 3 位时返回 409。 */
    public static final int MIN_CANDIDATES = 3;

    private RelaxationAdvisor() {
    }

    /** 候选 ≥ 3 位直接放行；不足时抛 DetailBusinessException（409 + relaxable ≥ 1 项）。 */
    public static void ensureEnoughCandidates(int validCount,
                                              RecallStats stats,
                                              int timeStarvedCount,
                                              int styleStarvedCount,
                                              EffectiveDemand demand) {
        if (validCount >= MIN_CANDIDATES) {
            return;
        }
        RecallStats recallStats = stats == null ? RecallStats.empty() : stats;
        String reason = insufficientReason(validCount, recallStats);
        List<RelaxableCondition> relaxable = suggestions(recallStats, timeStarvedCount, styleStarvedCount, demand);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("insufficientReason", reason);
        details.put("relaxable", relaxable);
        throw DetailBusinessException.of(ErrorCode.INSUFFICIENT_TEACHERS, reason, details);
    }

    // ---------------------------------------------------------------- suggestions

    static List<RelaxableCondition> suggestions(RecallStats stats,
                                                int timeStarvedCount,
                                                int styleStarvedCount,
                                                EffectiveDemand demand) {
        List<RelaxableCondition> result = new ArrayList<>();

        // DISTANCE：建议值 = 3 × 当前半径（仅有需求侧半径约束且存在被距离淘汰者时给出）
        Integer radius = demand.radiusMeters();
        if (radius != null && radius > 0 && stats.eliminatedByDistance() >= 1) {
            result.add(new RelaxableCondition(RelaxCode.DISTANCE,
                    radius + "m", 3 * radius + "m", (int) stats.eliminatedByDistance()));
        }

        // TIME：放宽到全周 08:00-21:00（估算 = 打分时段交集为 0 的候选数）
        if (timeStarvedCount >= 1) {
            result.add(new RelaxableCondition(RelaxCode.TIME,
                    timeSlotsSummary(demand.timeSlots()), "全周 08:00-21:00", timeStarvedCount));
        }

        // STYLE：清空风格交集约束（估算 = 风格交集为 0 的候选数）
        List<String> personalityTags = demand.personalityTags();
        if (personalityTags != null && !personalityTags.isEmpty() && styleStarvedCount >= 1) {
            result.add(new RelaxableCondition(RelaxCode.STYLE,
                    "性格标签：" + String.join("、", personalityTags), "不限授课风格", styleStarvedCount));
        }

        // BUDGET：budgetMax × 1.5（估算 = 仅被预算淘汰的教师数）
        if (stats.eliminatedByBudget() >= 1) {
            result.add(new RelaxableCondition(RelaxCode.BUDGET,
                    demand.budgetMax() + " 分/课时", budgetSuggestion(demand), (int) stats.eliminatedByBudget()));
        }

        // ONLINE：仅线下需求时可放宽为允许线上（估算 = 无地点基准点/不可线上的教师数）
        if (demand.isOffline() && stats.eliminatedByOnline() >= 1) {
            result.add(new RelaxableCondition(RelaxCode.ONLINE,
                    "仅线下", "允许线上（改用线上授课）", (int) stats.eliminatedByOnline()));
        }

        // 极端场景兜底（如索引为空、各条件淘汰计数全为 0）：保证契约 relaxable ≥ 1 项
        if (result.isEmpty()) {
            result.add(new RelaxableCondition(RelaxCode.BUDGET,
                    demand.budgetMax() + " 分/课时", budgetSuggestion(demand), 1));
            if (demand.isOffline()) {
                result.add(new RelaxableCondition(RelaxCode.ONLINE, "仅线下", "允许线上（改用线上授课）", 1));
            }
            if (radius != null && radius > 0) {
                result.add(new RelaxableCondition(RelaxCode.DISTANCE, radius + "m", 3 * radius + "m", 1));
            }
        }
        return List.copyOf(result);
    }

    /** 取淘汰计数最大者的可读原因，均无淘汰时使用通用表述（≤128 字符）。 */
    static String insufficientReason(int validCount, RecallStats stats) {
        RelaxCode dominant = null;
        long max = 0;
        Map<RelaxCode, Long> candidates = new LinkedHashMap<>();
        candidates.put(RelaxCode.DISTANCE, stats.eliminatedByDistance());
        candidates.put(RelaxCode.BUDGET, stats.eliminatedByBudget());
        candidates.put(RelaxCode.ONLINE, stats.eliminatedByOnline());
        for (Map.Entry<RelaxCode, Long> entry : candidates.entrySet()) {
            if (entry.getValue() > max) {
                max = entry.getValue();
                dominant = entry.getKey();
            }
        }
        String prefix;
        if (dominant == RelaxCode.DISTANCE) {
            prefix = "半径内可授课教师仅";
        } else if (dominant == RelaxCode.BUDGET) {
            prefix = "预算内可授课教师仅";
        } else if (dominant == RelaxCode.ONLINE) {
            prefix = "当前模式下可授课教师仅";
        } else if (stats.eliminatedByGrade() > 0 || stats.eliminatedBySubject() > 0) {
            prefix = "学段/科目匹配的可授课教师仅";
        } else {
            prefix = "符合当前条件的可推荐教师仅";
        }
        return prefix + " " + validCount + " 位，可尝试放宽以下条件";
    }

    private static String budgetSuggestion(EffectiveDemand demand) {
        return Math.round(demand.budgetMax() * 1.5) + " 分/课时";
    }

    private static String timeSlotsSummary(List<Map<String, Object>> timeSlots) {
        if (timeSlots == null || timeSlots.isEmpty()) {
            return "未填时段";
        }
        Map<String, Object> first = timeSlots.get(0);
        String firstSlot = "周" + first.get("dayOfWeek") + " " + first.get("startTime")
                + "-" + first.get("endTime");
        return timeSlots.size() == 1
                ? firstSlot
                : firstSlot + " 等 " + timeSlots.size() + " 个时段";
    }
}
