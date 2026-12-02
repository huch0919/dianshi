package com.dianshi.matching;

import java.util.List;

import com.dianshi.matching.reason.MatchReason;

/**
 * 契约 MatchResponse：matchNo + weightVersion + 候选（≤5）。
 */
public record MatchResponse(String matchNo, String weightVersion, List<Candidate> candidates) {
}
