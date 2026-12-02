package com.dianshi.matching.relax;

/**
 * 契约 RelaxableCondition：code / currentValue / suggestedValue / estimatedNewCandidates
 * 四项必填；estimatedNewCandidates ≥ 1（按建议放宽后预计可新增的候选数）。
 */
public record RelaxableCondition(
        RelaxCode code,
        String currentValue,
        String suggestedValue,
        int estimatedNewCandidates) {
}
