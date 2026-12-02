package com.dianshi.demand.web;

import java.util.List;
import java.util.Map;

/**
 * 建档/改档请求体（契约 DemandCreate）。
 * required: studentNo/gradeBand/weakSubjects/personalityTags/learningGoal/budgetMin/budgetMax/timeSlots/mode；
 * guardianConsent 未成年人必填且 confirmed=true；locationHint 线下必填（不落业务库明文）。
 */
public record DemandCreateCommand(
        String studentNo,
        String gradeBand,
        GuardianConsent guardianConsent,
        List<String> weakSubjects,
        List<String> personalityTags,
        String learningGoal,
        Long budgetMin,
        Long budgetMax,
        List<Map<String, Object>> timeSlots,
        String mode,
        String locationHint) {

    /** 监护人单独授权（契约 guardianConsent）。 */
    public record GuardianConsent(
            boolean confirmed,
            String policyVersion,
            String channel) {
    }
}
