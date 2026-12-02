package com.dianshi.matching.relax;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.dianshi.common.error.DetailBusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.matching.EffectiveDemand;
import com.dianshi.matching.MatchCommand;
import com.dianshi.matching.recall.RecallStats;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * T110 放宽建议验收：候选 &lt; 3 抛 409 且 relaxable ≥ 1（estimatedNewCandidates ≥ 1）；
 * ≥ 3 不抛；各 code 的 currentValue/suggestedValue 合理（DISTANCE 建议值 = 3×当前半径、
 * TIME=全周 08:00-21:00、STYLE=不限风格、BUDGET=×1.5、ONLINE=允许线上且仅线下需求给出）。
 */
class RelaxationAdvisorTest {

    private static final DemandProfile OFFLINE_DEMAND = new DemandProfile(
            1L, "D20261201000000000001", 5L, 2, List.of("MATH_K12"), List.of("内向"),
            "巩固数学基础", 10000L, 20000L,
            List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
            "OFFLINE", "31.2304,121.4737", true, "ACTIVE", Instant.now());

    private static final RecallStats STATS = new RecallStats(2, 0, 0, 3, 4, 6);

    @Test
    void fewerThanThreeCandidatesThrows409WithNonEmptyRelaxable() {
        DetailBusinessException exception = thrown(2, STATS, demandWithRadius(3000));

        assertThat(exception.errorCode()).isEqualTo(ErrorCode.INSUFFICIENT_TEACHERS);
        assertThat(exception.errorCode().httpStatus()).isEqualTo(409);
        assertThat(exception.errorCode().code()).isEqualTo(42201);

        String reason = String.valueOf(exception.details().get("insufficientReason"));
        assertThat(reason).isNotBlank();
        assertThat(reason.length()).as("insufficientReason ≤ 128 字符").isLessThanOrEqualTo(128);
        assertThat(reason).contains("2");

        List<RelaxableCondition> relaxable = relaxableOf(exception);
        assertThat(relaxable).as("契约 relaxable.minItems=1").isNotEmpty();
        assertThat(relaxable).allSatisfy(condition -> {
            assertThat(condition.currentValue()).isNotBlank();
            assertThat(condition.suggestedValue()).isNotBlank();
            assertThat(condition.estimatedNewCandidates()).isGreaterThanOrEqualTo(1);
        });
    }

    @Test
    void threeOrMoreCandidatesDoNotThrow() {
        assertThatCode(() -> RelaxationAdvisor.ensureEnoughCandidates(3, STATS, 1, 1, demand()))
                .doesNotThrowAnyException();
        assertThatCode(() -> RelaxationAdvisor.ensureEnoughCandidates(5, RecallStats.empty(), 0, 0, demand()))
                .doesNotThrowAnyException();
    }

    @Test
    void distanceSuggestionIsThreeTimesCurrentRadius() {
        DetailBusinessException exception = thrown(1, STATS, demandWithRadius(3000));

        RelaxableCondition distance = find(exception, RelaxCode.DISTANCE);
        assertThat(distance.currentValue()).isEqualTo("3000m");
        assertThat(distance.suggestedValue()).as("建议值 = 3×当前半径").isEqualTo("9000m");
        assertThat(distance.estimatedNewCandidates()).isEqualTo(6);
    }

    @Test
    void timeStyleBudgetOnlineSuggestionsFollowContractSemantics() {
        DetailBusinessException exception = thrown(2, STATS, demand());

        RelaxableCondition time = find(exception, RelaxCode.TIME);
        assertThat(time.suggestedValue()).isEqualTo("全周 08:00-21:00");
        assertThat(time.currentValue()).contains("周1").contains("18:00-20:00");

        RelaxableCondition style = find(exception, RelaxCode.STYLE);
        assertThat(style.suggestedValue()).isEqualTo("不限授课风格");
        assertThat(style.currentValue()).contains("内向");

        RelaxableCondition budget = find(exception, RelaxCode.BUDGET);
        assertThat(budget.suggestedValue()).as("budgetMax × 1.5").isEqualTo("30000 分/课时");
        assertThat(budget.currentValue()).isEqualTo("20000 分/课时");
        assertThat(budget.estimatedNewCandidates()).isEqualTo(3);

        RelaxableCondition online = find(exception, RelaxCode.ONLINE);
        assertThat(online.suggestedValue()).isEqualTo("允许线上（改用线上授课）");
        assertThat(online.currentValue()).isEqualTo("仅线下");
        assertThat(online.estimatedNewCandidates()).isEqualTo(4);
    }

    @Test
    void onlineSuggestionIsOmittedForOnlineDemand() {
        DemandProfile onlineDemand = new DemandProfile(1L, "D20261201000000000002", 5L, 1,
                List.of("MATH_K12"), List.of(), "线上补数学", 10000L, 20000L,
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                "ONLINE", null, true, "ACTIVE", Instant.now());
        EffectiveDemand demand = EffectiveDemand.of(onlineDemand, "JUNIOR", null);

        DetailBusinessException exception = thrown(2, STATS, demand);

        assertThat(codes(exception)).as("线上需求不给出 ONLINE 放宽建议").doesNotContain(RelaxCode.ONLINE);
        assertThat(codes(exception)).as("线上需求无地理约束，不给出 DISTANCE 建议").doesNotContain(RelaxCode.DISTANCE);
    }

    @Test
    void fallbackKeepsAtLeastOneSuggestionWhenAllCountsAreZero() {
        DetailBusinessException exception = thrown(0, RecallStats.empty(), demandWithRadius(3000));

        List<RelaxableCondition> relaxable = relaxableOf(exception);
        assertThat(relaxable).as("极端场景仍保证 relaxable ≥ 1").isNotEmpty();
        assertThat(relaxable).allSatisfy(c -> assertThat(c.estimatedNewCandidates()).isGreaterThanOrEqualTo(1));
    }

    @Test
    void insufficientReasonPrefersDominantEliminationBucket() {
        // 距离淘汰最多 → 半径内表述
        DetailBusinessException distanceDominant =
                thrown(2, new RecallStats(2, 0, 0, 1, 2, 9), demandWithRadius(3000));
        assertThat(String.valueOf(distanceDominant.details().get("insufficientReason"))).contains("半径内");

        // 预算淘汰最多 → 预算内表述
        DetailBusinessException budgetDominant =
                thrown(2, new RecallStats(2, 0, 0, 9, 1, 1), demandWithRadius(3000));
        assertThat(String.valueOf(budgetDominant.details().get("insufficientReason"))).contains("预算内");
    }

    // ---------------------------------------------------------------- helpers

    private static EffectiveDemand demand() {
        return EffectiveDemand.of(OFFLINE_DEMAND, "JUNIOR", null);
    }

    private static EffectiveDemand demandWithRadius(int radiusMeters) {
        return EffectiveDemand.of(OFFLINE_DEMAND, "JUNIOR",
                new MatchCommand.RelaxOverrides(radiusMeters, null, null, null));
    }

    private static DetailBusinessException thrown(int validCount, RecallStats stats, EffectiveDemand demand) {
        return catchThrowableOfType(
                () -> RelaxationAdvisor.ensureEnoughCandidates(validCount, stats, 1, 1, demand),
                DetailBusinessException.class);
    }

    private static RelaxableCondition find(DetailBusinessException exception, RelaxCode code) {
        return relaxableOf(exception).stream()
                .filter(condition -> condition.code() == code)
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺少放宽建议: " + code));
    }

    private static List<RelaxCode> codes(DetailBusinessException exception) {
        return relaxableOf(exception).stream().map(RelaxableCondition::code).toList();
    }

    @SuppressWarnings("unchecked")
    private static List<RelaxableCondition> relaxableOf(DetailBusinessException exception) {
        return (List<RelaxableCondition>) (List<?>) exception.details().get("relaxable");
    }
}
