package com.dianshi.demand.demand;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 建档/改档响应（契约 Demand = DemandCreate 字段 + demandNo/version/createdAt/minorFlag/
 * consentStatus/consentRef/maskedFields）。locationHint 为请求回显，服务端不落业务库明文。
 */
public record DemandView(
        String studentNo,
        String gradeBand,
        List<String> weakSubjects,
        List<String> personalityTags,
        String learningGoal,
        long budgetMin,
        long budgetMax,
        List<Map<String, Object>> timeSlots,
        String mode,
        String locationHint,
        String demandNo,
        int version,
        Instant createdAt,
        boolean minorFlag,
        String consentStatus,
        String consentRef,
        List<String> maskedFields) {
}
