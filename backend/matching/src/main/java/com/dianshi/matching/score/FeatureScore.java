package com.dianshi.matching.score;

/**
 * 单特征打分结果：score 为 0..1 归一值，contribution = round(weight_i × score_i)
 * （0–10000 整数标尺内的贡献度），evidence 携带可核对数字。
 */
public record FeatureScore(FeatureCode code, double score, int contribution, String evidence) {
}
