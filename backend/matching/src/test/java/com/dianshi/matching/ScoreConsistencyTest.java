package com.dianshi.matching;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import com.dianshi.matching.reason.MatchReason;
import com.dianshi.matching.recall.EsTeacherRecall;
import com.dianshi.matching.recall.RecalledTeacher;
import com.dianshi.matching.result.MatchResultRepository;
import com.dianshi.matching.score.FeatureCode;
import com.dianshi.matching.score.RuleScorer;
import com.dianshi.matching.score.WeightConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * T038 排序一致性验收：同输入两次匹配候选顺序一致（含 teacherNo 平局裁决）；
 * MatchCommand 的「高付费意愿」未使用标记（willingToPayMore）对结果零影响——
 * 两个仅差该标记的 cmd 产出完全一致的候选；仅提升某教师 creditScore（600→900）
 * 后其排名上升且 CREDIT.contribution 按公式同步增大。
 */
class ScoreConsistencyTest {

    private static final String DEMAND_NO = "D20261201000000000003";
    private static final long GUARDIAN = 777L;

    // ---------------------------------------------------------------- deterministic order

    @Test
    void sameInputProducesSameCandidateOrderWithTeacherNoTiebreak() throws Throwable {
        MatchResponse first = freshRun(teacherSet(), cmd(null));
        MatchResponse second = freshRun(teacherSet(), cmd(null));

        List<String> order1 = first.candidates().stream().map(Candidate::teacherNo).toList();
        List<String> order2 = second.candidates().stream().map(Candidate::teacherNo).toList();

        assertThat(order1).isEqualTo(order2);

        // T-SCORE-A 与 T-SCORE-B 除编号外完全一致（totalScore 相同）→ teacherNo 升序平局裁决
        int indexA = order1.indexOf("T-SCORE-A");
        int indexB = order1.indexOf("T-SCORE-B");
        assertThat(indexA).isGreaterThanOrEqualTo(0);
        assertThat(indexB).isGreaterThan(indexA);
        assertThat(first.candidates().get(indexA).totalScore())
                .isEqualTo(first.candidates().get(indexB).totalScore());
    }

    // ---------------------------------------------------------------- unused premium marker

    @Test
    void willingToPayMoreMarkerDoesNotChangeRanking() throws Throwable {
        MatchResponse withoutMarker = freshRun(teacherSet(), cmd(null));
        MatchResponse withMarker = freshRun(teacherSet(), cmd(Boolean.TRUE));

        assertThat(withMarker.candidates())
                .as("「高付费意愿」标记未参与召回/打分/排序（排序不可售卖）")
                .isEqualTo(withoutMarker.candidates());
        assertThat(withMarker.candidates().stream().map(Candidate::totalScore).toList())
                .isEqualTo(withoutMarker.candidates().stream().map(Candidate::totalScore).toList());
    }

    // ---------------------------------------------------------------- credit promotion

    @Test
    void creditPromotionRaisesRankAndRecomputesContribution() throws Throwable {
        // 学科/风格/时段/距离/半径全同 → totalScore 差异仅来自 CREDIT
        MatchResponse before = freshRun(teacherSet(), cmd(null));
        Candidate lowCredit = before.candidates().stream()
                .filter(candidate -> candidate.teacherNo().equals("T-PROMO"))
                .findFirst().orElseThrow();
        int contributionBefore = contributionOf(lowCredit);
        int rankBefore = before.candidates().indexOf(lowCredit);

        // 信用分 600 → 900
        List<Teacher> promoted = teacherSet().stream()
                .map(teacher -> teacher.teacherNo().equals("T-PROMO") ? teacher("T-PROMO", 900) : teacher)
                .toList();
        MatchResponse after = freshRun(promoted, cmd(null));
        Candidate promotedCandidate = after.candidates().stream()
                .filter(candidate -> candidate.teacherNo().equals("T-PROMO"))
                .findFirst().orElseThrow();
        int contributionAfter = contributionOf(promotedCandidate);
        int rankAfter = after.candidates().indexOf(promotedCandidate);

        // 按公式复算：contribution = round(1500 × clamp((credit−300)/700, 0, 1))
        assertThat(contributionBefore).isEqualTo(643);
        assertThat(contributionAfter).isEqualTo(1286);
        assertThat(rankAfter).as("信用分提升后排名上升（从末位到首位）").isEqualTo(0);
        assertThat(rankBefore).isEqualTo(3);
        assertThat(contributionAfter).isGreaterThan(contributionBefore);
        // creditScoreUsed 快照跟随打分取用值（候选响应中的展示分同步更新）
        assertThat(promotedCandidate.creditScore()).isEqualTo(900);
    }

    // ---------------------------------------------------------------- harness

    private List<Teacher> teacherSet() {
        return List.of(
                teacher("T-SCORE-A", 800),
                teacher("T-SCORE-B", 800),
                teacher("T-LEAD", 850),
                teacher("T-PROMO", 600));
    }

    private static MatchCommand cmd(Boolean willingToPayMore) {
        return new MatchCommand(DEMAND_NO, null, null, willingToPayMore);
    }

    private MatchResponse freshRun(List<Teacher> teachers, MatchCommand command) throws Throwable {
        // 每次独立装配（含独立内存幂等桩），保证两次执行各自完整走匹配链路
        DemandProfileRepository demandRepository = mock(DemandProfileRepository.class);
        StudentProfileRepository studentRepository = mock(StudentProfileRepository.class);
        TeacherRepository teacherRepository = mock(TeacherRepository.class);
        EsTeacherRecall recall = mock(EsTeacherRecall.class);
        MatchResultRepository matchResultRepository = mock(MatchResultRepository.class);

        when(demandRepository.findByDemandNoLatest(DEMAND_NO)).thenReturn(Optional.of(demand()));
        when(studentRepository.findById(5L)).thenReturn(Optional.of(student()));
        for (Teacher teacher : teachers) {
            when(teacherRepository.findByTeacherNo(teacher.teacherNo()))
                    .thenReturn(Optional.of(teacher));
            when(teacherRepository.findIdByTeacherNo(teacher.teacherNo()))
                    .thenReturn(Optional.of(101L));
        }
        when(recall.recall(any())).thenReturn(teachers.stream()
                .map(teacher -> new RecalledTeacher(teacher.teacherNo(), 600))
                .toList());

        ObjectMapper mapper = new ObjectMapper();
        MatchApplicationService service = new MatchApplicationService(demandRepository, studentRepository,
                teacherRepository, recall, new RuleScorer(), matchResultRepository,
                new IdempotencyEngine(new MatchApplicationServiceTest.SharedIdempotencyRepository(),
                        new MatchApplicationServiceTest.SharedIdempotencyStore(), mapper, 60, 24),
                mapper);
        return service.executeMatch(GUARDIAN, command).data();
    }

    private static int contributionOf(Candidate candidate) {
        MatchReason credit = candidate.reasons().stream()
                .filter(reason -> reason.featureCode() == FeatureCode.CREDIT)
                .findFirst().orElseThrow();
        assertThat(credit.weightBps()).isEqualTo(WeightConfig.weight(FeatureCode.CREDIT));
        return credit.contribution();
    }

    // ---------------------------------------------------------------- fixtures

    static DemandProfile demand() {
        return new DemandProfile(3L, DEMAND_NO, 5L, 1, List.of("MATH_K12"), List.of("内向"),
                "巩固数学基础", 10000L, 20000L,
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                "OFFLINE", "31.2304,121.4737", true, "ACTIVE", Instant.now());
    }

    static StudentProfile student() {
        return new StudentProfile(5L, "ST0001", GUARDIAN, "PS-ST0001", "学生0001",
                "JUNIOR", null, false, null, "ACTIVE", Instant.now());
    }

    /** 除编号/信用分外完全一致（学科/风格/时段/半径/单价全同），隔离 CREDIT 对排序的影响。 */
    static Teacher teacher(String teacherNo, int creditScore) {
        return new Teacher(teacherNo, 9L, "老师" + teacherNo, "PERSON-REF", List.of("MATH_K12"), "JUNIOR",
                List.of("内向"), 5, Teacher.VerifyStatus.APPROVED, Instant.parse("2026-01-01T00:00:00Z"),
                null, 15000L, true, null, null, null, creditScore, "T1",
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                "ACTIVE", 0);
    }
}
