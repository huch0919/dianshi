package com.dianshi.matching;

import java.util.List;
import java.util.Map;

import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.matching.recall.RecallQuery;

/**
 * 有效需求（effectiveDemand）：以当前版本 demand_profile 为基底、应用本次
 * relaxOverrides 后的<b>纯内存派生视图</b>——只影响本次召回与打分（T110 验收），
 * 绝不改写 demand_profile 的任何版本行。
 */
public record EffectiveDemand(
        DemandProfile base,
        String gradeBand,
        List<Map<String, Object>> timeSlots,
        long budgetMin,
        long budgetMax,
        String mode,
        Integer radiusMeters,
        String locationHint) {

    /** overrides 为空时与原档案完全一致。onlineOnly=true 时本次按线上召回与打分。 */
    public static EffectiveDemand of(DemandProfile demand, String gradeBand,
                                     MatchCommand.RelaxOverrides overrides) {
        List<Map<String, Object>> effectiveSlots =
                overrides != null && overrides.timeSlots() != null ? overrides.timeSlots() : demand.timeSlots();
        long effectiveBudgetMax =
                overrides != null && overrides.budgetMax() != null ? overrides.budgetMax() : demand.budgetMax();
        boolean onlineOnly = overrides != null && Boolean.TRUE.equals(overrides.onlineOnly());
        String mode = onlineOnly ? "ONLINE" : demand.mode();
        Integer radiusMeters = overrides == null ? null : overrides.radiusMeters();
        return new EffectiveDemand(demand, gradeBand, effectiveSlots, demand.budgetMin(), effectiveBudgetMax,
                mode, radiusMeters, demand.locationRef());
    }

    /** 打分器使用的有效 DemandProfile 视图（仅内存派生，绝不落库）。 */
    public DemandProfile toDemandProfile() {
        DemandProfile base = this.base;
        return new DemandProfile(base.id(), base.demandNo(), base.studentId(), base.version(),
                base.weakSubjects(), base.personalityTags(), base.learningGoal(),
                budgetMin(), budgetMax(), timeSlots(), mode(), base.locationRef(),
                base.active(), base.status(), base.createdAt());
    }

    public RecallQuery toRecallQuery() {
        return new RecallQuery(gradeBand, base.weakSubjects(), mode, budgetMin, budgetMax,
                radiusMeters, locationHint);
    }

    public boolean isOffline() {
        return "OFFLINE".equals(mode);
    }

    public List<String> personalityTags() {
        return base.personalityTags() == null ? List.of() : base.personalityTags();
    }
}
