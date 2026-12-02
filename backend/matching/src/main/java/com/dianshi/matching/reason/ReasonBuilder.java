package com.dianshi.matching.reason;

import java.util.ArrayList;
import java.util.List;

import com.dianshi.matching.score.FeatureCode;
import com.dianshi.matching.score.FeatureScore;
import com.dianshi.matching.score.ScoredCandidate;
import com.dianshi.matching.score.WeightConfig;

/**
 * 可解释理由组装器（T035）：FeatureScore → 契约 MatchReason，六项齐全
 * （缺项视为契约违规）；Σ contribution = totalScore 由 ScoreConsistencyTest 断言。
 */
public final class ReasonBuilder {

    private ReasonBuilder() {
    }

    public static List<MatchReason> build(ScoredCandidate scored) {
        List<MatchReason> reasons = new ArrayList<>();
        for (FeatureScore feature : scored.features()) {
            Boolean coldStart = feature.code() == FeatureCode.SIMILAR_EFFECT && scored.coldStart()
                    ? Boolean.TRUE
                    : null;
            reasons.add(new MatchReason(feature.code(), feature.code().label(),
                    WeightConfig.weight(feature.code()), feature.contribution(), feature.evidence(), coldStart));
        }
        if (reasons.size() != FeatureCode.values().length) {
            throw new IllegalStateException("匹配理由必须六项齐全，当前 " + reasons.size() + " 项");
        }
        return List.copyOf(reasons);
    }

    public static long sumContribution(List<MatchReason> reasons) {
        return reasons.stream().mapToLong(MatchReason::contribution).sum();
    }
}
