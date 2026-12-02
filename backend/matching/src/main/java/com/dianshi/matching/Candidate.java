package com.dianshi.matching;

import java.util.List;
import java.util.Map;

import com.dianshi.matching.reason.MatchReason;

/**
 * 契约 Candidate：明码单价与可解释理由，不含任何付费因子。
 * creditScore 为展示用当前信用分；本次排序实际取用的快照值见 reasons 中 CREDIT 特征
 * 与 match_result.credit_score_used。
 */
public record Candidate(
        String teacherNo,
        String displayName,
        String gradeBand,
        List<String> styleTags,
        long unitPrice,
        List<Map<String, Object>> availableSlots,
        Integer distanceMeters,
        boolean onlineEnabled,
        Integer creditScore,
        int totalScore,
        List<MatchReason> reasons) {
}
