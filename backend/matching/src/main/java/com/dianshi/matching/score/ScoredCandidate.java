package com.dianshi.matching.score;

import java.util.List;

import com.dianshi.catalog.domain.Teacher;

/**
 * 单个候选教师的打分快照：六项特征贡献度之和即 totalScore（整数，天然满足
 * data-model §4 的 Σcontribution = total_score 求和一致性约束）。
 */
public record ScoredCandidate(
        Teacher teacher,
        Integer distanceMeters,
        int totalScore,
        boolean coldStart,
        List<FeatureScore> features) {

    public FeatureScore feature(FeatureCode code) {
        return features.stream()
                .filter(item -> item.code() == code)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("缺少特征打分: " + code));
    }
}
