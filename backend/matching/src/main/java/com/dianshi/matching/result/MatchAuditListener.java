package com.dianshi.matching.result;

import java.util.LinkedHashMap;
import java.util.Map;

import com.dianshi.matching.Candidate;
import com.dianshi.matching.MatchResponse;

/**
 * 匹配审计组装辅助（T029）：真正的落痕由 platform-common 的 AuditAspect 在
 * executeMatch（标注 {@code @Audited(action = "MATCH_CREATED", targetType = "MATCH")}）
 * 成功返回 AuditOutcome 时写入 audit_log（每次匹配恰一条）；
 * 本类只负责把 weights_version 与候选 teacherNo/totalScores 组织为审计 after 值。
 */
public final class MatchAuditListener {

    private MatchAuditListener() {
    }

    /** 审计 after 值：weightsVersion + demandNo/version + 候选 teacherNo 与 totalScores（按 rank 对齐）。 */
    public static Map<String, Object> afterMatch(String demandNo, int demandVersion, MatchResponse response) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("weightsVersion", response.weightVersion());
        after.put("demandNo", demandNo);
        after.put("version", demandVersion);
        after.put("candidateTeacherNos", response.candidates().stream().map(Candidate::teacherNo).toList());
        after.put("totalScores", response.candidates().stream().map(Candidate::totalScore).toList());
        return after;
    }
}
