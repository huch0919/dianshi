package com.dianshi.matching.result;

import java.time.Instant;
import java.util.List;

import com.dianshi.matching.reason.MatchReason;

/**
 * match_result 行（data-model §4）。reasons/total_score/credit_score_used/weights_version
 * 一经写入不可修改——对应仓储 {@link MatchResultRepository} 不提供任何修改它们的
 * 方法（仅 insert + status 推进），保证排序证据可复现。
 */
public record MatchResultRecord(
        Long id,
        String matchNo,
        long demandId,
        int demandVersion,
        long teacherId,
        int rankNo,
        int totalScore,
        int creditScoreUsed,
        List<MatchReason> reasons,
        boolean coldStart,
        String weightsVersion,
        MatchResultState status,
        Instant createdAt) {
}
