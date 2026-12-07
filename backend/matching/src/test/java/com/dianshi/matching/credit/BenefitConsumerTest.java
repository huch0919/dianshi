package com.dianshi.matching.credit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.matching.score.FeatureCode;
import com.dianshi.matching.score.FeatureScore;
import com.dianshi.matching.score.ScoredCandidate;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * T108 验收（matching 消费曝光配额与派单优先级，均不得进入排序分）：
 * <ul>
 *   <li>教师积分权益提升后排序名次、总分与六项可解释特征均不变；</li>
 *   <li>配额用尽后不再出现在曝光位；</li>
 *   <li>派单队列按优先级调整顺序，且不新增权重项；</li>
 *   <li>权益到期后回落默认行为。</li>
 * </ul>
 */
class BenefitConsumerTest {

    private static final Instant NOW = Instant.parse("2026-06-15T00:00:00Z");

    private BenefitConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new BenefitConsumer(new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("积分权益不进入排序分：过滤/重排后总分与六项特征保持不变")
    void benefitsNeverEnterScoreOrReasons() {
        ScoredCandidate high = candidate("T-HIGH", 600);
        ScoredCandidate low = candidate("T-LOW", 500);
        consumer.consume(event("T-LOW", "PRIORITY_BOOST", "1", "2026-07-01T00:00:00Z"));
        consumer.consume(event("T-LOW", "EXPOSURE_QUOTA", "10", "2026-07-01T00:00:00Z"));

        List<ScoredCandidate> ranked = List.of(high, low);
        List<ScoredCandidate> exposed = consumer.applyExposureQuota(ranked);
        List<ScoredCandidate> dispatched = consumer.orderDispatchQueue(ranked);

        for (ScoredCandidate original : ranked) {
            ScoredCandidate after = byTeacher(exposed, original.teacher().teacherNo());
            assertThat(after.totalScore()).isEqualTo(original.totalScore());
            assertThat(after.features()).isEqualTo(original.features());
            assertThat(after.features()).hasSize(FeatureCode.values().length);
        }
        // 曝光名次仍按排序分（高在前），不被积分权益改写
        assertThat(exposed).extracting(c -> c.teacher().teacherNo()).containsExactly("T-HIGH", "T-LOW");
        // 派单队列仅按优先级调整顺序，分值集合不变、未被改写
        assertThat(dispatched).extracting(ScoredCandidate::totalScore).containsExactlyInAnyOrder(600, 500);
        assertThat(byTeacher(dispatched, "T-HIGH").features()).isEqualTo(high.features());
        assertThat(byTeacher(dispatched, "T-LOW").features()).isEqualTo(low.features());
    }

    @Test
    @DisplayName("配额用尽后不再出现在曝光位（每次曝光消耗一次）")
    void exposureQuotaExhaustion() {
        consumer.consume(event("T-A", "EXPOSURE_QUOTA", "2", "2026-07-01T00:00:00Z"));
        List<ScoredCandidate> ranked = List.of(candidate("T-A", 600));

        assertThat(consumer.applyExposureQuota(ranked)).hasSize(1); // 剩 1
        assertThat(consumer.applyExposureQuota(ranked)).hasSize(1); // 剩 0
        assertThat(consumer.applyExposureQuota(ranked)).isEmpty();  // 用尽
    }

    @Test
    @DisplayName("无配额权益的教师不受曝光过滤影响")
    void teachersWithoutBenefitAreUnlimited() {
        List<ScoredCandidate> ranked = List.of(candidate("T-FREE", 500));
        for (int i = 0; i < 5; i++) {
            assertThat(consumer.applyExposureQuota(ranked)).hasSize(1);
        }
    }

    @Test
    @DisplayName("派单队列按优先级排序，同级保持原顺序")
    void dispatchQueueOrderedByPriority() {
        ScoredCandidate normal1 = candidate("T-N1", 600);
        ScoredCandidate boosted = candidate("T-BOOST", 500);
        ScoredCandidate slow = candidate("T-SLOW", 700);
        ScoredCandidate normal2 = candidate("T-N2", 400);
        consumer.consume(event("T-BOOST", "PRIORITY_BOOST", "1", "2026-07-01T00:00:00Z"));
        consumer.consume(event("T-SLOW", "PRIORITY_BOOST", "3", "2026-07-01T00:00:00Z"));

        List<ScoredCandidate> ordered = consumer.orderDispatchQueue(
                List.of(normal1, boosted, slow, normal2));

        // 优先级 1 → 2(原序 T-N1,T-N2) → 3
        assertThat(ordered).extracting(c -> c.teacher().teacherNo())
                .containsExactly("T-BOOST", "T-N1", "T-N2", "T-SLOW");
        // 可解释字段不新增权重项：仍为六项
        assertThat(ordered.get(0).features()).hasSize(FeatureCode.values().length);
    }

    @Test
    @DisplayName("权益到期回落：过期配额不再限制、过期优先级回到默认")
    void expiredBenefitsFallBack() {
        consumer.consume(event("T-OLD", "EXPOSURE_QUOTA", "1", "2026-06-01T00:00:00Z")); // 已过期
        consumer.consume(event("T-OLD", "PRIORITY_BOOST", "1", "2026-06-01T00:00:00Z")); // 已过期

        List<ScoredCandidate> ranked = List.of(candidate("T-OLD", 500));
        for (int i = 0; i < 3; i++) {
            assertThat(consumer.applyExposureQuota(ranked)).hasSize(1); // 过期配额不限制
        }
        assertThat(consumer.orderDispatchQueue(ranked)).hasSize(1); // 过期优先级无副作用
    }

    // ---------------------------------------------------------------- fixtures

    private static ScoredCandidate byTeacher(List<ScoredCandidate> items, String teacherNo) {
        return items.stream().filter(c -> c.teacher().teacherNo().equals(teacherNo))
                .findFirst().orElseThrow();
    }

    private static String event(String teacherNo, String itemType, String benefitValue, String expiresAt) {
        return """
                {"redemptionNo":"CR-1","teacherNo":"%s","teacherId":1,"itemType":"%s",
                 "benefitValue":"%s","effectiveFrom":"2026-06-01T00:00:00Z","expiresAt":"%s"}
                """.formatted(teacherNo, itemType, benefitValue, expiresAt);
    }

    private static ScoredCandidate candidate(String teacherNo, int totalScore) {
        FeatureCode[] codes = FeatureCode.values();
        int base = totalScore / codes.length;
        List<FeatureScore> features = new ArrayList<>();
        int assigned = 0;
        for (int i = 0; i < codes.length; i++) {
            int contribution = i == codes.length - 1 ? totalScore - assigned : base;
            assigned += contribution;
            features.add(new FeatureScore(codes[i], 1.0, contribution, codes[i].name()));
        }
        Teacher teacher = new Teacher(teacherNo, 1L, "教师" + teacherNo, "ref-" + teacherNo,
                List.of("MATH"), "PRIMARY", List.of("PATIENT"), 3,
                Teacher.VerifyStatus.APPROVED, null, null, 10000L, true, 1000,
                31.2, 121.4, 600, "T1", List.of(), "ACTIVE", 0L);
        return new ScoredCandidate(teacher, 1000, totalScore, false, features);
    }
}
