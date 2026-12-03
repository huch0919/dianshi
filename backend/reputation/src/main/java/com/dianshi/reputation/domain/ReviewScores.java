package com.dianshi.reputation.domain;

import java.util.Map;

/**
 * 四维评分（FR-025：讲得清楚、有耐心、效果可感知、守时与沟通，1–5 分）。
 * <p>
 * 以 {@code Map} 形态落 {@code review.scores} JSON 列；四键缺一即非法（T064 验收：
 * 缺 {@code punctuality} 返回 422）。
 *
 * @param clarity        讲得清楚
 * @param patience       有耐心
 * @param effectiveness  效果可感知
 * @param punctuality    守时与沟通
 */
public record ReviewScores(int clarity, int patience, int effectiveness, int punctuality) {

    private static final int MIN = 1;
    private static final int MAX = 5;

    public ReviewScores {
        validate(clarity, "clarity");
        validate(patience, "patience");
        validate(effectiveness, "effectiveness");
        validate(punctuality, "punctuality");
    }

    private static void validate(int score, String dimension) {
        if (score < MIN || score > MAX) {
            throw new IllegalArgumentException(
                    "评分维度 " + dimension + " 必须在 " + MIN + "–" + MAX + " 之间，实际值：" + score);
        }
    }

    /** 落 JSON 列前的序列化形态（键序固定，四键缺一即构造失败）。 */
    public Map<String, Integer> asMap() {
        return Map.of(
                "clarity", clarity,
                "patience", patience,
                "effectiveness", effectiveness,
                "punctuality", punctuality);
    }

    /** 四维平均分（保留两位小数），供聚合统计。 */
    public double average() {
        return (clarity + patience + effectiveness + punctuality) / 4.0;
    }
}
