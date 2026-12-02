package com.dianshi.matching.score;

/**
 * 匹配六特征（契约 MatchReason.featureCode 枚举，data-model §4 白名单固定）。
 * 中文标签与理由输出同源，保证 reason JSON 与 API 展示一致。
 */
public enum FeatureCode {

    SUBJECT("学科匹配"),
    TIME("时间匹配"),
    LOCATION("位置匹配"),
    STYLE("风格匹配"),
    SIMILAR_EFFECT("相似学员效果"),
    CREDIT("信用积分");

    private final String label;

    FeatureCode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
