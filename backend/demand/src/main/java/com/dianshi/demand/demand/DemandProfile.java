package com.dianshi.demand.demand;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 需求档案（表 demand_profile，版本化）。demand_no 标识同一需求的版本链，
 * 每次修改插入新版本并将旧版本 active=0，禁止 UPDATE 覆盖历史（支撑历史可解释性）。
 */
public record DemandProfile(
        Long id,
        String demandNo,
        long studentId,
        int version,
        List<String> weakSubjects,
        List<String> personalityTags,
        String learningGoal,
        long budgetMin,
        long budgetMax,
        List<Map<String, Object>> timeSlots,
        String mode,
        String locationRef,
        boolean active,
        String status,
        Instant createdAt) {
}
