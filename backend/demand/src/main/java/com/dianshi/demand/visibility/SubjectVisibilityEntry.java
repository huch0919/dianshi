package com.dianshi.demand.visibility;

import java.time.Instant;

/**
 * 科目可见性规则（T074）：{@code subjectCode} 在指定学段/地区下的展示开关。
 * {@code gradeBand}/{@code region} 为空字符串表示「不限」。
 */
public record SubjectVisibilityEntry(
        String subjectCode,
        String gradeBand,
        String region,
        boolean visible,
        Long updatedBy,
        Instant updatedAt) {

    /** 规则具体度：地区+学段 4 &gt; 仅学段/仅地区 2 &gt; 全局 0。 */
    public int specificity() {
        int score = 0;
        if (gradeBand != null && !gradeBand.isEmpty()) {
            score += 2;
        }
        if (region != null && !region.isEmpty()) {
            score += 2;
        }
        return score;
    }
}
