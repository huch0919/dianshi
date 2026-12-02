package com.dianshi.matching.reason;

import com.dianshi.matching.score.FeatureCode;

/**
 * 契约 MatchReason（reasons JSON 与 API 同源）：六项特征齐全，featureCode 白名单固定。
 * coldStart 仅在 SIMILAR_EFFECT 因数据不足取中性分时非 null。
 */
public record MatchReason(
        FeatureCode featureCode,
        String featureLabel,
        int weightBps,
        int contribution,
        String evidence,
        Boolean coldStart) {
}
