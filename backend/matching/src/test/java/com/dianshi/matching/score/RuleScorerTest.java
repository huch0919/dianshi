package com.dianshi.matching.score;

import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.demand.demand.DemandProfile;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * T034 六特征规则打分验收：权重合计 10000；科目全交集/全无交集/部分交集贡献正确；
 * CREDIT 贡献可由信用分按公式复算；TIME 同 dayOfWeek 且窗口相交判定正确
 * （08:00-10:00 与 09:00-11:00 相交）；距离贡献单调（近 &gt; 远）。
 * demand/teacher fixtures 供 reason 包测试复用（public static）。
 */
public class RuleScorerTest {

    private final RuleScorer scorer = new RuleScorer();

    // ---------------------------------------------------------------- weights

    @Test
    void weightsSumIsExactly10000() {
        assertThatCode(WeightConfig::assertSumIs10000).doesNotThrowAnyException();
        int sum = 0;
        for (FeatureCode code : FeatureCode.values()) {
            sum += WeightConfig.weight(code);
        }
        assertThat(sum).isEqualTo(10000);
        assertThat(WeightConfig.VERSION).isEqualTo("W1");
    }

    // ---------------------------------------------------------------- subject

    @Test
    void subjectFullIntersectionScoresFullWeight() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of(), "OFFLINE");
        Teacher teacher = teacher("T1", List.of("MATH_K12", "PHYSICS_K12"), List.of(), 700);

        FeatureScore subject = scorer.score(demand, teacher, 1000).feature(FeatureCode.SUBJECT);

        assertThat(subject.score()).isEqualTo(1.0);
        assertThat(subject.contribution()).isEqualTo(3000);
        assertThat(subject.evidence()).contains("1/1");
    }

    @Test
    void subjectNoIntersectionScoresZero() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of(), "OFFLINE");
        Teacher teacher = teacher("T1", List.of("ENGLISH_K12"), List.of(), 700);

        FeatureScore subject = scorer.score(demand, teacher, 1000).feature(FeatureCode.SUBJECT);

        assertThat(subject.score()).isEqualTo(0.0);
        assertThat(subject.contribution()).isEqualTo(0);
        assertThat(subject.evidence()).contains("0/1");
    }

    @Test
    void subjectPartialIntersectionProportional() {
        DemandProfile demand = demand(List.of("MATH_K12", "PHYSICS_K12"), List.of(), "OFFLINE");
        Teacher teacher = teacher("T1", List.of("MATH_K12"), List.of(), 700);

        FeatureScore subject = scorer.score(demand, teacher, 1000).feature(FeatureCode.SUBJECT);

        assertThat(subject.score()).isEqualTo(0.5);
        assertThat(subject.contribution()).isEqualTo(1500);
        assertThat(subject.evidence()).contains("1/2");
    }

    // ---------------------------------------------------------------- credit

    @Test
    void creditContributionIsRecomputableFromSnapshot() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of(), "OFFLINE");
        Teacher teacher = teacher("T1", List.of("MATH_K12"), List.of(), 720);

        FeatureScore credit = scorer.score(demand, teacher, 1000).feature(FeatureCode.CREDIT);

        assertThat(credit.score()).isEqualTo(0.6);
        assertThat(credit.contribution()).isEqualTo(900);
        assertThat(credit.evidence()).contains("信用分 720").contains("900");
    }

    @Test
    void creditClampsAndRoundsByFormula() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of(), "OFFLINE");
        assertThat(scorer.score(demand, teacher("T1", List.of("MATH_K12"), List.of(), 600), null)
                .feature(FeatureCode.CREDIT).contribution()).isEqualTo(643);
        assertThat(scorer.score(demand, teacher("T1", List.of("MATH_K12"), List.of(), 900), null)
                .feature(FeatureCode.CREDIT).contribution()).isEqualTo(1286);
        assertThat(scorer.score(demand, teacher("T1", List.of("MATH_K12"), List.of(), 200), null)
                .feature(FeatureCode.CREDIT).contribution()).isEqualTo(0);
        assertThat(scorer.score(demand, teacher("T1", List.of("MATH_K12"), List.of(), 1100), null)
                .feature(FeatureCode.CREDIT).contribution()).isEqualTo(1500);
    }

    // ---------------------------------------------------------------- time

    @Test
    void timeOverlappingWindowsOnSameDayCount() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of(),
                List.of(Map.of("dayOfWeek", 1, "startTime", "08:00", "endTime", "10:00")), "OFFLINE");
        Teacher teacher = teacher("T1", List.of("MATH_K12"), List.of(),
                List.of(Map.of("dayOfWeek", 1, "startTime", "09:00", "endTime", "11:00")), 700);

        FeatureScore time = scorer.score(demand, teacher, null).feature(FeatureCode.TIME);

        assertThat(time.score()).isEqualTo(1.0);
        assertThat(time.contribution()).isEqualTo(2000);
        assertThat(time.evidence()).contains("1/1");
    }

    @Test
    void timeDifferentDayDoesNotCount() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of(),
                List.of(Map.of("dayOfWeek", 2, "startTime", "08:00", "endTime", "10:00")), "OFFLINE");
        Teacher teacher = teacher("T1", List.of("MATH_K12"), List.of(),
                List.of(Map.of("dayOfWeek", 1, "startTime", "09:00", "endTime", "11:00")), 700);

        FeatureScore time = scorer.score(demand, teacher, null).feature(FeatureCode.TIME);

        assertThat(time.score()).isEqualTo(0.0);
        assertThat(time.contribution()).isEqualTo(0);
    }

    @Test
    void timeProportionalAcrossMultipleSlots() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of(), List.of(
                Map.of("dayOfWeek", 1, "startTime", "08:00", "endTime", "10:00"),
                Map.of("dayOfWeek", 3, "startTime", "18:00", "endTime", "20:00")), "OFFLINE");
        Teacher teacher = teacher("T1", List.of("MATH_K12"), List.of(),
                List.of(Map.of("dayOfWeek", 1, "startTime", "09:00", "endTime", "11:00")), 700);

        FeatureScore time = scorer.score(demand, teacher, null).feature(FeatureCode.TIME);

        assertThat(time.score()).isEqualTo(0.5);
        assertThat(time.contribution()).isEqualTo(1000);
        assertThat(time.evidence()).contains("1/2");
    }

    @Test
    void timeEmptyDemandSlotsTakeNeutralScore() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of(), List.of(), "OFFLINE");
        Teacher teacher = teacher("T1", List.of("MATH_K12"), List.of(), List.of(), 700);

        FeatureScore time = scorer.score(demand, teacher, null).feature(FeatureCode.TIME);

        assertThat(time.score()).isEqualTo(0.5);
        assertThat(time.contribution()).isEqualTo(1000);
    }

    // ---------------------------------------------------------------- location

    @Test
    void locationDistanceContributionIsMonotonic() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of(), "OFFLINE");
        // 同一教师半径 3000m：600/1500/3000/4000 距离的贡献必须严格递减
        int close = scorer.score(demand, teacher("T1", List.of("MATH_K12"), List.of(), 700), 600)
                .feature(FeatureCode.LOCATION).contribution();
        int mid = scorer.score(demand, teacher("T1", List.of("MATH_K12"), List.of(), 700), 1500)
                .feature(FeatureCode.LOCATION).contribution();
        int edge = scorer.score(demand, teacher("T1", List.of("MATH_K12"), List.of(), 700), 3000)
                .feature(FeatureCode.LOCATION).contribution();
        int beyond = scorer.score(demand, teacher("T1", List.of("MATH_K12"), List.of(), 700), 4000)
                .feature(FeatureCode.LOCATION).contribution();

        assertThat(close).isEqualTo(1350);  // 1 − 0.5×600/3000 = 0.90
        assertThat(mid).isEqualTo(1125);    // 1 − 0.5×1500/3000 = 0.75
        assertThat(edge).isEqualTo(750);    // 1 − 0.5×3000/3000 = 0.50
        assertThat(beyond).isEqualTo(0);    // 超半径
        assertThat(close).isGreaterThan(mid);
        assertThat(mid).isGreaterThan(edge);
        assertThat(edge).isGreaterThan(beyond);
    }

    @Test
    void locationModesAndMissingDistance() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of(), "ONLINE");
        assertThat(scorer.score(demand, teacher("T1", List.of("MATH_K12"), List.of(), 700), null)
                .feature(FeatureCode.LOCATION).contribution()).isEqualTo(1500);

        Teacher offlineOnly = new Teacher("T2", 9L, "老师", "REF", List.of("MATH_K12"), "JUNIOR",
                List.of(), 5, Teacher.VerifyStatus.APPROVED, null, null, 15000L,
                false, 3000, null, null, 700, "T1", List.of(), "ACTIVE", 0);
        assertThat(scorer.score(demand, offlineOnly, null)
                .feature(FeatureCode.LOCATION).contribution()).isEqualTo(0);

        DemandProfile either = demand(List.of("MATH_K12"), List.of(), "EITHER");
        assertThat(scorer.score(either, teacher("T1", List.of("MATH_K12"), List.of(), 700), null)
                .feature(FeatureCode.LOCATION).contribution()).isEqualTo(750);

        DemandProfile offline = demand(List.of("MATH_K12"), List.of(), "OFFLINE");
        assertThat(scorer.score(offline, teacher("T1", List.of("MATH_K12"), List.of(), 700), null)
                .feature(FeatureCode.LOCATION).contribution()).isEqualTo(750);

        // 教师 radiusM 为空视为不限：有距离即全额覆盖
        Teacher unlimited = new Teacher("T3", 9L, "老师", "REF", List.of("MATH_K12"), "JUNIOR",
                List.of(), 5, Teacher.VerifyStatus.APPROVED, null, null, 15000L,
                true, null, null, null, 700, "T1", List.of(), "ACTIVE", 0);
        assertThat(scorer.score(offline, unlimited, 820)
                .feature(FeatureCode.LOCATION).contribution()).isEqualTo(1500);
    }

    // ---------------------------------------------------------------- style / similar

    @Test
    void styleIntersectionProportionalAndNeutralWhenEmpty() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of("内向"), "OFFLINE");
        Teacher matching = teacher("T1", List.of("MATH_K12"), List.of("内向"), 700);
        Teacher different = teacher("T1", List.of("MATH_K12"), List.of("幽默"), 700);

        assertThat(scorer.score(demand, matching, null).feature(FeatureCode.STYLE).contribution()).isEqualTo(1000);
        assertThat(scorer.score(demand, different, null).feature(FeatureCode.STYLE).contribution()).isEqualTo(0);

        DemandProfile noTags = demand(List.of("MATH_K12"), List.of(), "OFFLINE");
        assertThat(scorer.score(noTags, matching, null).feature(FeatureCode.STYLE).contribution()).isEqualTo(500);
    }

    @Test
    void similarEffectTakesNeutralScoreWithColdStartFlag() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of(), "OFFLINE");
        Teacher teacher = teacher("T1", List.of("MATH_K12"), List.of(), 700);

        ScoredCandidate scored = scorer.score(demand, teacher, null);

        assertThat(scored.coldStart()).isTrue();
        assertThat(scored.feature(FeatureCode.SIMILAR_EFFECT).score()).isEqualTo(0.5);
        assertThat(scored.feature(FeatureCode.SIMILAR_EFFECT).contribution())
                .as("round(1000bps × 0.5) = 500")
                .isEqualTo(500);
    }

    // ---------------------------------------------------------------- total

    @Test
    void totalScoreEqualsSumOfSixContributions() {
        DemandProfile demand = demand(List.of("MATH_K12"), List.of("内向"), "OFFLINE");
        Teacher teacher = teacher("T1", List.of("MATH_K12"), List.of("内向"), 700);

        ScoredCandidate scored = scorer.score(demand, teacher, 1000);

        int sum = scored.features().stream().mapToInt(FeatureScore::contribution).sum();
        assertThat(scored.features()).hasSize(6);
        assertThat(scored.totalScore()).isEqualTo(sum);
        assertThat(scored.totalScore()).isBetween(0, 10000);
    }

    // ---------------------------------------------------------------- fixtures

    public static DemandProfile demand(List<String> weakSubjects, List<String> personalityTags, String mode) {
        return demand(weakSubjects, personalityTags,
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")), mode);
    }

    public static DemandProfile demand(List<String> weakSubjects, List<String> personalityTags,
                                       List<Map<String, Object>> timeSlots, String mode) {
        return new DemandProfile(1L, "D20261201000000000001", 5L, 1, weakSubjects, personalityTags,
                "巩固数学基础", 10000L, 20000L, timeSlots, mode, "31.2304,121.4737",
                true, "ACTIVE", Instant.now());
    }

    public static Teacher teacher(String teacherNo, List<String> subjectCodes, List<String> styleTags, int creditScore) {
        return new Teacher(teacherNo, 9L, "编程猫老师", "PERSON-REF", subjectCodes, "JUNIOR", styleTags, 5,
                Teacher.VerifyStatus.APPROVED, Instant.parse("2026-01-01T00:00:00Z"),
                LocalDate.of(2027, 6, 30), 15000L, true, 3000, null, null, creditScore,
                "T1", List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                "ACTIVE", 0);
    }

    public static Teacher teacher(String teacherNo, List<String> subjectCodes, List<String> styleTags,
                                  List<Map<String, Object>> availability, int creditScore) {
        return new Teacher(teacherNo, 9L, "编程猫老师", "PERSON-REF", subjectCodes, "JUNIOR", styleTags, 5,
                Teacher.VerifyStatus.APPROVED, Instant.parse("2026-01-01T00:00:00Z"),
                LocalDate.of(2027, 6, 30), 15000L, true, 3000, null, null, creditScore,
                "T1", availability, "ACTIVE", 0);
    }
}
