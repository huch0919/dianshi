package com.dianshi.matching.reason;

import java.util.List;

import com.dianshi.matching.score.FeatureCode;
import com.dianshi.matching.score.FeatureScore;
import com.dianshi.matching.score.RuleScorer;
import com.dianshi.matching.score.RuleScorerTest;
import com.dianshi.matching.score.ScoredCandidate;
import com.dianshi.matching.score.WeightConfig;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T035 可解释理由验收：六项齐全；Σ contribution = totalScore；CREDIT.featureLabel
 * 与贡献可复算一致；每条 evidence 非空且含可核对数字；coldStart 仅 SIMILAR_EFFECT 非 null。
 */
class ReasonBuilderTest {

    private final RuleScorer scorer = new RuleScorer();

    @Test
    void buildsAllSixReasonsInWhitelistOrder() {
        ScoredCandidate scored = scored();
        List<MatchReason> reasons = ReasonBuilder.build(scored);

        assertThat(reasons).hasSize(FeatureCode.values().length);
        assertThat(reasons.stream().map(MatchReason::featureCode))
                .containsExactly(FeatureCode.SUBJECT, FeatureCode.TIME, FeatureCode.LOCATION,
                        FeatureCode.STYLE, FeatureCode.SIMILAR_EFFECT, FeatureCode.CREDIT);
    }

    @Test
    void sumOfContributionsEqualsTotalScore() {
        ScoredCandidate scored = scored();
        List<MatchReason> reasons = ReasonBuilder.build(scored);

        assertThat(ReasonBuilder.sumContribution(reasons))
                .as("data-model §4：Σ contribution = total_score")
                .isEqualTo(scored.totalScore());
    }

    @Test
    void creditReasonLabelAndContributionAreRecomputable() {
        List<MatchReason> reasons = ReasonBuilder.build(scored());

        MatchReason credit = reasons.stream()
                .filter(reason -> reason.featureCode() == FeatureCode.CREDIT)
                .findFirst().orElseThrow();

        assertThat(credit.featureLabel()).isEqualTo("信用积分");
        assertThat(credit.weightBps()).isEqualTo(WeightConfig.weight(FeatureCode.CREDIT));
        double expectedScore = Math.max(0, Math.min(1, (700 - 300) / 700.0));
        assertThat(credit.contribution())
                .isEqualTo((int) Math.round(WeightConfig.weight(FeatureCode.CREDIT) * expectedScore));
        assertThat(credit.evidence()).contains("信用分 700");
    }

    @Test
    void everyEvidenceIsNotBlankAndCarriesNumbers() {
        List<MatchReason> reasons = ReasonBuilder.build(scored());

        for (MatchReason reason : reasons) {
            assertThat(reason.evidence()).as("%s 的 evidence", reason.featureCode()).isNotBlank();
            assertThat(reason.evidence()).as("%s 的 evidence 必含可核对数字", reason.featureCode())
                    .matches(".*\\d+.*");
            assertThat(reason.weightBps()).isEqualTo(WeightConfig.weight(reason.featureCode()));
        }
    }

    @Test
    void coldStartFlagOnlyOnSimilarEffect() {
        List<MatchReason> reasons = ReasonBuilder.build(scored());

        for (MatchReason reason : reasons) {
            if (reason.featureCode() == FeatureCode.SIMILAR_EFFECT) {
                assertThat(reason.coldStart()).as("SIMILAR_EFFECT 冷启动标记").isTrue();
            } else {
                assertThat(reason.coldStart()).as("%s 不携带冷启动标记", reason.featureCode()).isNull();
            }
        }
    }

    @Test
    void featureLabelsAreChineseAndWeightBpsFollowConfig() {
        List<MatchReason> reasons = ReasonBuilder.build(scored());

        for (MatchReason reason : reasons) {
            assertThat(reason.featureLabel()).isEqualTo(reason.featureCode().label());
            assertThat(reason.featureLabel()).isNotBlank();
        }
        assertThat(reasons.stream().mapToInt(MatchReason::weightBps).sum()).isEqualTo(10000);
    }

    @Test
    void contributionsMatchFeatureScoresTimesWeights() {
        ScoredCandidate scored = scored();
        List<MatchReason> reasons = ReasonBuilder.build(scored);

        for (MatchReason reason : reasons) {
            FeatureScore feature = scored.feature(reason.featureCode());
            assertThat(reason.contribution())
                    .isEqualTo((int) Math.round(WeightConfig.weight(reason.featureCode()) * feature.score()));
        }
    }

    private ScoredCandidate scored() {
        return scorer.score(
                RuleScorerTest.demand(List.of("MATH_K12"), List.of("内向"), "OFFLINE"),
                RuleScorerTest.teacher("T1", List.of("MATH_K12"), List.of("内向"), 700),
                1000);
    }
}
