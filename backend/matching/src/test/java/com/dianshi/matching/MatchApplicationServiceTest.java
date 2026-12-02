package com.dianshi.matching;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.DetailBusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.common.idempotency.IdempotencyRecord;
import com.dianshi.common.idempotency.IdempotencyRepository;
import com.dianshi.common.idempotency.IdempotencyStore;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import com.dianshi.matching.reason.ReasonBuilder;
import com.dianshi.matching.recall.EsTeacherRecall;
import com.dianshi.matching.recall.RecallStats;
import com.dianshi.matching.recall.RecalledTeacher;
import com.dianshi.matching.relax.RelaxableCondition;
import com.dianshi.matching.result.MatchResultRecord;
import com.dianshi.matching.result.MatchResultRepository;
import com.dianshi.matching.result.MatchResultState;
import com.dianshi.matching.score.RuleScorer;
import com.dianshi.matching.score.WeightConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T028 匹配链路验收（Mockito + 内存幂等桩）：同 cmd 两次执行 → 同 matchNo 且
 * match_result 只落一轮；候选 ≥ 3 正常落库（rank 1..N、credit_score_used=教师信用分、
 * weights_version=W1、六项理由齐全）；候选 &lt; 3 → DetailBusinessException
 * （HTTP 409 + relaxable 非空 + estimatedNewCandidates ≥ 1）；relaxOverrides 后成功且
 * demand 仓储 deactivateOlder/insertNewVersion 零调用；归属不符 FORBIDDEN。
 */
class MatchApplicationServiceTest {

    private static final String DEMAND_NO = "D20261201000000000001";
    private static final long GUARDIAN = 777L;

    private DemandProfileRepository demandRepository;
    private StudentProfileRepository studentRepository;
    private TeacherRepository teacherRepository;
    private EsTeacherRecall recall;
    private MatchResultRepository matchResultRepository;
    private SharedIdempotencyRepository idempotencyRepository;
    private SharedIdempotencyStore idempotencyStore;
    private MatchApplicationService service;

    @BeforeEach
    void setUp() {
        demandRepository = mock(DemandProfileRepository.class);
        studentRepository = mock(StudentProfileRepository.class);
        teacherRepository = mock(TeacherRepository.class);
        recall = mock(EsTeacherRecall.class);
        matchResultRepository = mock(MatchResultRepository.class);
        idempotencyRepository = new SharedIdempotencyRepository();
        idempotencyStore = new SharedIdempotencyStore();

        when(demandRepository.findByDemandNoLatest(DEMAND_NO)).thenReturn(Optional.of(demand()));
        when(studentRepository.findById(5L)).thenReturn(Optional.of(student()));

        stubTeachers(900, 800, 700, 600);
        service = service();
    }

    // ---------------------------------------------------------------- happy path

    @Test
    void sameCommandTwiceReplaysSameMatchNoWithSingleInsertRound() throws Throwable {
        AuditOutcomeHolder first = run(cmd());
        AuditOutcomeHolder second = run(cmd());

        assertThat(second.response().matchNo())
                .as("同 cmd 幂等重放 → 同 matchNo")
                .isEqualTo(first.response().matchNo());
        assertThat(second.response().candidates()).isEqualTo(first.response().candidates());
        assertThat(second.response().weightVersion()).isEqualTo(WeightConfig.VERSION);

        // 只落一轮：4 位候选各一行
        List<MatchResultRecord> rows = capturedInserts(4);
        for (int i = 0; i < rows.size(); i++) {
            MatchResultRecord row = rows.get(i);
            assertThat(row.rankNo()).isEqualTo(i + 1);
            assertThat(row.matchNo()).isEqualTo(first.response().matchNo());
            assertThat(row.demandId()).isEqualTo(1L);
            assertThat(row.demandVersion()).isEqualTo(2);
            assertThat(row.status()).isEqualTo(MatchResultState.SHOWN);
            assertThat(row.weightsVersion()).isEqualTo(WeightConfig.VERSION);
            assertThat(row.coldStart()).isTrue();
            assertThat(row.reasons()).hasSize(6);
            assertThat(ReasonBuilder.sumContribution(row.reasons())).isEqualTo(row.totalScore());
            assertThat(row.creditScoreUsed())
                    .as("credit_score_used = 打分时教师信用分快照")
                    .isEqualTo(first.response().candidates().get(i).creditScore());
        }
        // 排序：totalScore DESC → 信用分 900/800/700/600 依次为 rank 1..4
        assertThat(rows.stream().map(MatchResultRecord::creditScoreUsed).toList())
                .containsExactly(900, 800, 700, 600);

        // T029 审计内容：targetNo=matchNo，after 含 weightsVersion 与候选列表
        assertThat(first.outcome().targetNo()).isEqualTo(first.response().matchNo());
        Map<?, ?> after = (Map<?, ?>) first.outcome().after();
        assertThat(after.get("weightsVersion")).isEqualTo(WeightConfig.VERSION);
        assertThat(after.get("demandNo")).isEqualTo(DEMAND_NO);
        assertThat(after.get("version")).isEqualTo(2);
        assertThat((List<String>) after.get("candidateTeacherNos")).containsExactly("T1", "T2", "T3", "T4");
        assertThat((List<Integer>) after.get("totalScores")).hasSize(4);
    }

    @Test
    void limitIsClampedToContractRange() throws Throwable {
        AuditOutcomeHolder clipped = run(new MatchCommand(DEMAND_NO, 2, null, null));
        assertThat(clipped.response().candidates()).as("limit<3 收敛到 3").hasSize(3);
        assertThat(clipped.response().candidates().stream().map(Candidate::teacherNo).toList())
                .containsExactly("T1", "T2", "T3");
    }

    // ---------------------------------------------------------------- relax overrides

    @Test
    void relaxOverridesNeverPersistDemandProfile() throws Throwable {
        MatchCommand.RelaxOverrides overrides =
                new MatchCommand.RelaxOverrides(9000, List.of(Map.of("dayOfWeek", 6,
                        "startTime", "09:00", "endTime", "12:00")), 30000L, true);
        MatchCommand command = new MatchCommand(DEMAND_NO, null, overrides, null);

        AuditOutcomeHolder holder = run(command);

        assertThat(holder.response().candidates()).isNotEmpty();
        verify(demandRepository, never()).deactivateOlder(anyLong(), anyInt());
        verify(demandRepository, never()).insertNewVersion(any(DemandProfile.class));
        // 落库仍挂原 demand 版本行（demandId=1, version=2），不产生新版本
        List<MatchResultRecord> rows = capturedInserts(4);
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.demandId()).isEqualTo(1L);
            assertThat(row.demandVersion()).isEqualTo(2);
        });
    }

    // ---------------------------------------------------------------- insufficient

    @Test
    void fewerThanThreeCandidatesThrows409WithRelaxable() {
        when(recall.recall(any())).thenReturn(List.of(
                new RecalledTeacher("T1", 500), new RecalledTeacher("T2", 800)));
        when(recall.collectStats(any())).thenReturn(new RecallStats(2, 0, 0, 3, 4, 6));

        DetailBusinessException detail = catchThrowableOfType(
                () -> service.executeMatch(GUARDIAN, cmd()),
                DetailBusinessException.class);

        assertThat(detail.errorCode()).isEqualTo(ErrorCode.INSUFFICIENT_TEACHERS);
        assertThat(detail.errorCode().httpStatus()).as("契约 createMatch 仅声明 409").isEqualTo(409);
        assertThat(String.valueOf(detail.details().get("insufficientReason"))).isNotBlank();
        assertThat((List<?>) detail.details().get("relaxable"))
                .as("契约 relaxable.minItems=1")
                .isNotEmpty()
                .allSatisfy(item -> {
                    assertThat(item).isInstanceOf(RelaxableCondition.class);
                    assertThat(((RelaxableCondition) item).estimatedNewCandidates()).isGreaterThanOrEqualTo(1);
                });

        verify(matchResultRepository, never()).insertMatchResult(any(MatchResultRecord.class));
        verify(demandRepository, never()).deactivateOlder(anyLong(), anyInt());
        verify(demandRepository, never()).insertNewVersion(any(DemandProfile.class));
    }

    // ---------------------------------------------------------------- ownership & not found

    @Test
    void ownershipMismatchIsForbiddenWithoutRecall() {
        assertThatThrownBy(() -> service.executeMatch(888L, cmd()))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        verify(recall, never()).recall(any());
        verify(matchResultRepository, never()).insertMatchResult(any(MatchResultRecord.class));
    }

    @Test
    void unknownDemandReturnsNotFound() {
        when(demandRepository.findByDemandNoLatest("D-NOPE")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.executeMatch(GUARDIAN, new MatchCommand("D-NOPE", null, null, null)))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).errorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    // ---------------------------------------------------------------- fixtures & fakes

    private MatchApplicationService service() {
        ObjectMapper mapper = new ObjectMapper();
        IdempotencyEngine engine = new IdempotencyEngine(idempotencyRepository, idempotencyStore, mapper, 60, 24);
        return new MatchApplicationService(demandRepository, studentRepository, teacherRepository,
                recall, new RuleScorer(), matchResultRepository, engine, mapper);
    }

    private AuditOutcomeHolder run(MatchCommand command) throws Throwable {
        var outcome = service.executeMatch(GUARDIAN, command);
        return new AuditOutcomeHolder(outcome, outcome.data());
    }

    private static MatchCommand cmd() {
        return new MatchCommand(DEMAND_NO, null, null, null);
    }

    private void stubTeachers(int... credits) {
        String[] nos = {"T1", "T2", "T3", "T4"};
        int[] distances = {500, 800, 1200, 2000};
        List<RecalledTeacher> recalled = new java.util.ArrayList<>();
        for (int i = 0; i < nos.length; i++) {
            when(teacherRepository.findByTeacherNo(nos[i])).thenReturn(Optional.of(teacher(nos[i], credits[i])));
            when(teacherRepository.findIdByTeacherNo(nos[i])).thenReturn(Optional.of(101L + i));
            recalled.add(new RecalledTeacher(nos[i], distances[i]));
        }
        when(recall.recall(any())).thenReturn(recalled);
    }

    static DemandProfile demand() {
        return new DemandProfile(1L, DEMAND_NO, 5L, 2, List.of("MATH_K12"), List.of("内向"),
                "巩固数学基础", 10000L, 20000L,
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                "OFFLINE", "31.2304,121.4737", true, "ACTIVE", Instant.now());
    }

    static StudentProfile student() {
        return new StudentProfile(5L, "ST0001", GUARDIAN, "PS-ST0001", "学生0001",
                "JUNIOR", null, false, null, "ACTIVE", Instant.now());
    }

    static Teacher teacher(String teacherNo, int creditScore) {
        return new Teacher(teacherNo, 9L, "老师" + teacherNo, "PERSON-REF", List.of("MATH_K12"), "JUNIOR",
                List.of("内向"), 5, Teacher.VerifyStatus.APPROVED, Instant.parse("2026-01-01T00:00:00Z"),
                null, 15000L, true, null, null, null, creditScore, "T1",
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                "ACTIVE", 0);
    }

    private List<MatchResultRecord> capturedInserts(int expected) {
        ArgumentCaptor<MatchResultRecord> captor = ArgumentCaptor.forClass(MatchResultRecord.class);
        verify(matchResultRepository, times(expected)).insertMatchResult(captor.capture());
        return captor.getAllValues();
    }

    private record AuditOutcomeHolder(com.dianshi.common.audit.AuditOutcome<MatchResponse> outcome,
                                      MatchResponse response) {
    }

    /** 进程内幂等仓储桩：多次调用共享（模拟同一 DB）。 */
    static class SharedIdempotencyRepository implements IdempotencyRepository {
        final Map<String, IdempotencyRecord> records = new LinkedHashMap<>();

        @Override
        public synchronized Optional<IdempotencyRecord> find(String idemKey) {
            return Optional.ofNullable(records.get(idemKey));
        }

        @Override
        public synchronized boolean insert(IdempotencyRecord record) {
            if (records.containsKey(record.idemKey())) {
                return false;
            }
            records.put(record.idemKey(), record);
            return true;
        }

        @Override
        public synchronized int markSucceeded(String idemKey, String resultRef) {
            IdempotencyRecord existing = records.get(idemKey);
            if (existing == null || existing.finished()) {
                return 0;
            }
            records.put(idemKey, new IdempotencyRecord(existing.idemKey(), existing.scope(),
                    existing.requestHash(), resultRef, existing.createdAt()));
            return 1;
        }

        @Override
        public synchronized int deleteUnfinished(String idemKey) {
            IdempotencyRecord existing = records.get(idemKey);
            if (existing == null || existing.finished()) {
                return 0;
            }
            records.remove(idemKey);
            return 1;
        }
    }

    /** 进程内幂等锁/结果桩：多次调用共享（模拟同一 Redis）。 */
    static class SharedIdempotencyStore implements IdempotencyStore {
        final Map<String, String> locks = new LinkedHashMap<>();
        final Map<String, String> results = new LinkedHashMap<>();

        @Override
        public synchronized boolean acquire(String lockKey, String requestHash, Duration ttl) {
            if (locks.containsKey(lockKey)) {
                return false;
            }
            locks.put(lockKey, requestHash);
            return true;
        }

        @Override
        public synchronized String lockHash(String lockKey) {
            return locks.get(lockKey);
        }

        @Override
        public synchronized void putResult(String resultRef, String payload, Duration ttl) {
            results.put(resultRef, payload);
        }

        @Override
        public synchronized Optional<String> getResult(String resultRef) {
            return Optional.ofNullable(results.get(resultRef));
        }

        @Override
        public synchronized void release(String lockKey) {
            locks.remove(lockKey);
        }
    }
}
