package com.dianshi.matching.score;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * 权重配置（bps，合计 10000）。排序因子仅六项（含 CREDIT），无任何付费因子——
 * match_result.weights_version 固定为 W1，写后不可改（data-model §4 约束）。
 * M5 调权时新增版本常量并灰度切换，不得原地修改本表。
 */
public final class WeightConfig {

    /** 权重配置版本：写入 match_result.weights_version，写后不可改。 */
    public static final String VERSION = "W1";

    private static final Map<FeatureCode, Integer> WEIGHTS;

    static {
        Map<FeatureCode, Integer> weights = new EnumMap<>(FeatureCode.class);
        weights.put(FeatureCode.SUBJECT, 3000);
        weights.put(FeatureCode.TIME, 2000);
        weights.put(FeatureCode.LOCATION, 1500);
        weights.put(FeatureCode.STYLE, 1000);
        weights.put(FeatureCode.SIMILAR_EFFECT, 1000);
        weights.put(FeatureCode.CREDIT, 1500);
        WEIGHTS = Collections.unmodifiableMap(weights);
        assertSumIs10000();
    }

    private WeightConfig() {
    }

    public static int weight(FeatureCode feature) {
        Integer value = WEIGHTS.get(feature);
        if (value == null) {
            throw new IllegalArgumentException("未配置权重的特征: " + feature);
        }
        return value;
    }

    /** 六特征权重合计必须为 10000 bps（0–10000 整数标尺），配置错误在类加载即失败。 */
    public static void assertSumIs10000() {
        int sum = WEIGHTS.values().stream().mapToInt(Integer::intValue).sum();
        if (sum != 10000) {
            throw new IllegalStateException("六特征权重合计必须为 10000 bps，当前: " + sum);
        }
    }
}
