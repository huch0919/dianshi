package com.dianshi.matching;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeMap;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.audit.AuditOutcome;
import com.dianshi.common.audit.Audited;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import com.dianshi.matching.reason.MatchReason;
import com.dianshi.matching.reason.ReasonBuilder;
import com.dianshi.matching.recall.EsTeacherRecall;
import com.dianshi.matching.recall.RecalledTeacher;
import com.dianshi.matching.relax.RelaxationAdvisor;
import com.dianshi.matching.result.MatchAuditListener;
import com.dianshi.matching.result.MatchResultRecord;
import com.dianshi.matching.result.MatchResultRepository;
import com.dianshi.matching.result.MatchResultState;
import com.dianshi.matching.score.FeatureCode;
import com.dianshi.matching.score.RuleScorer;
import com.dianshi.matching.score.ScoredCandidate;
import com.dianshi.matching.score.WeightConfig;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

/**
 * 可解释匹配应用服务（T028/T029）：归属校验 → 幂等 → ES 召回 → 规则打分 →
 * 理由组装 → 放宽建议（候选不足 3 位抛 409）→ 排序取前 N → match_result 落库。
 * <ul>
 *   <li>幂等键 match:{demandNo}:{version}，请求指纹为规范化 cmd JSON 的 SHA-256，
 *       同 cmd 重放同 matchNo 且不重复落库；</li>
 *   <li>relaxOverrides 只派生 effectiveDemand 影响本次召回与打分，绝不落库；</li>
 *   <li>排序仅六特征权重（teacherNo 平局裁决），无任何付费因子；</li>
 *   <li>方法返回 {@link AuditOutcome}，Controller 解包 .data()（参照 VerifyReviewService 模式）。</li>
 * </ul>
 */
@Service
public class MatchApplicationService {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DemandProfileRepository demandRepository;
    private final StudentProfileRepository studentRepository;
    private final TeacherRepository teacherRepository;
    private final EsTeacherRecall recall;
    private final RuleScorer scorer;
    private final MatchResultRepository matchResultRepository;
    private final IdempotencyEngine idempotencyEngine;
    private final ObjectMapper objectMapper;

    public MatchApplicationService(DemandProfileRepository demandRepository,
                                   StudentProfileRepository studentRepository,
                                   TeacherRepository teacherRepository,
                                   EsTeacherRecall recall,
                                   RuleScorer scorer,
                                   MatchResultRepository matchResultRepository,
                                   IdempotencyEngine idempotencyEngine,
                                   ObjectMapper objectMapper) {
        this.demandRepository = demandRepository;
        this.studentRepository = studentRepository;
        this.teacherRepository = teacherRepository;
        this.recall = recall;
        this.scorer = scorer;
        this.matchResultRepository = matchResultRepository;
        this.idempotencyEngine = idempotencyEngine;
        this.objectMapper = objectMapper;
    }

    /**
     * 发起匹配（契约 POST /v1/matches）。NOT_FOUND 40400 / 归属不符 FORBIDDEN /
     * 候选不足 409 (INSUFFICIENT_TEACHERS + relaxable)。
     */
    @Audited(action = "MATCH_CREATED", targetType = "MATCH")
    public AuditOutcome<MatchResponse> executeMatch(long guardianAccountId, MatchCommand cmd) throws Throwable {
        DemandProfile demand = demandRepository.findByDemandNoLatest(cmd.demandNo())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "需求档案不存在：" + cmd.demandNo()));
        StudentProfile student = studentRepository.findById(demand.studentId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND,
                        "学生档案不存在：studentId=" + demand.studentId()));
        if (student.guardianAccountId() != guardianAccountId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权为他人需求发起匹配");
        }
        MatchResponse response = idempotencyEngine.execute(
                "match:" + demand.demandNo() + ":" + demand.version(),
                "MATCH",
                requestHash(cmd),
                MatchResponse.class,
                () -> match(demand, student, cmd));
        return AuditOutcome.of(response.matchNo(), null,
                MatchAuditListener.afterMatch(demand.demandNo(), demand.version(), response), null, response);
    }

    // ---------------------------------------------------------------- pipeline

    private MatchResponse match(DemandProfile demand, StudentProfile student, MatchCommand cmd) {
        EffectiveDemand effective = EffectiveDemand.of(demand, student.gradeBand(), cmd.relaxOverrides());

        // ① ES 召回（含 distanceMeters）
        List<RecalledTeacher> recalled = recall.recall(effective.toRecallQuery());

        // ②③④ 逐候选解析档案 → 打分 → 六项理由
        List<ScoredCandidate> scored = new ArrayList<>();
        int timeStarved = 0;
        int styleStarved = 0;
        for (RecalledTeacher candidate : recalled) {
            Teacher teacher = teacherRepository.findByTeacherNo(candidate.teacherNo()).orElse(null);
            if (teacher == null) {
                // 索引与库短暂漂移：跳过该候选
                continue;
            }
            ScoredCandidate item = scorer.score(effective.toDemandProfile(), teacher, candidate.distanceMeters());
            scored.add(item);
            if (item.feature(FeatureCode.TIME).score() == 0) {
                timeStarved++;
            }
            if (item.feature(FeatureCode.STYLE).score() == 0) {
                styleStarved++;
            }
        }

        // ⑤ 候选 < 3 位：RelaxationAdvisor 产出 409 + relaxable（relaxOverrides 不落库）
        if (scored.size() < RelaxationAdvisor.MIN_CANDIDATES) {
            RelaxationAdvisor.ensureEnoughCandidates(scored.size(), recall.collectStats(effective.toRecallQuery()),
                    timeStarved, styleStarved, effective);
        }

        // ⑥ 排序（totalScore DESC、teacherNo ASC 平局裁决）取前 N
        List<ScoredCandidate> ranked = scored.stream()
                .sorted(Comparator.comparingInt(ScoredCandidate::totalScore).reversed()
                        .thenComparing(item -> item.teacher().teacherNo()))
                .limit(cmd.effectiveLimit())
                .toList();

        // ⑦ 逐候选落库（rank 1..N、credit_score_used 快照、reasons JSON、cold_start、weights_version）
        String matchNo = nextMatchNo();
        List<Candidate> candidates = new ArrayList<>();
        int rank = 1;
        for (ScoredCandidate item : ranked) {
            long teacherId = teacherRepository.findIdByTeacherNo(item.teacher().teacherNo())
                    .orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL_ERROR,
                            "候选教师档案缺失：" + item.teacher().teacherNo()));
            List<MatchReason> reasons = ReasonBuilder.build(item);
            matchResultRepository.insertMatchResult(new MatchResultRecord(
                    null, matchNo, demand.id(), demand.version(), teacherId, rank,
                    item.totalScore(), creditScoreUsed(item.teacher()), reasons, item.coldStart(),
                    WeightConfig.VERSION, MatchResultState.SHOWN, null));
            candidates.add(toCandidate(item, reasons));
            rank++;
        }

        // ⑧ 返回契约 MatchResponse
        return new MatchResponse(matchNo, WeightConfig.VERSION, candidates);
    }

    // ---------------------------------------------------------------- helpers

    private static Candidate toCandidate(ScoredCandidate scored, List<MatchReason> reasons) {
        Teacher teacher = scored.teacher();
        return new Candidate(
                teacher.teacherNo(),
                teacher.displayName(),
                teacher.gradeBand(),
                teacher.styleTags() == null ? List.of() : teacher.styleTags(),
                teacher.pricePerLesson(),
                teacher.availability() == null ? List.of() : teacher.availability(),
                scored.distanceMeters(),
                Boolean.TRUE.equals(teacher.onlineEnabled()),
                teacher.creditScore(),
                scored.totalScore(),
                reasons);
    }

    private static int creditScoreUsed(Teacher teacher) {
        return teacher.creditScore() == null ? 0 : teacher.creditScore();
    }

    /** matchNo = "M" + UTC 时间戳 + 6 位随机段（共 21 字符，与 demandNo 同风格）。 */
    private static String nextMatchNo() {
        return "M" + STAMP.format(java.time.Instant.now())
                + String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    /**
     * 幂等请求指纹：规范化 cmd JSON（limit 缺省收敛、relaxOverrides/willingToPayMore
     * 丢 null、TreeMap 键序稳定）的 SHA-256。
     */
    private String requestHash(MatchCommand cmd) {
        try {
            TreeMap<String, Object> canonical = new TreeMap<>();
            canonical.put("demandNo", cmd.demandNo());
            canonical.put("limit", cmd.effectiveLimit());
            if (cmd.relaxOverrides() != null) {
                MatchCommand.RelaxOverrides overrides = cmd.relaxOverrides();
                TreeMap<String, Object> normalized = new TreeMap<>();
                if (overrides.radiusMeters() != null) {
                    normalized.put("radiusMeters", overrides.radiusMeters());
                }
                if (overrides.timeSlots() != null) {
                    normalized.put("timeSlots", overrides.timeSlots());
                }
                if (overrides.budgetMax() != null) {
                    normalized.put("budgetMax", overrides.budgetMax());
                }
                if (overrides.onlineOnly() != null) {
                    normalized.put("onlineOnly", overrides.onlineOnly());
                }
                if (!normalized.isEmpty()) {
                    canonical.put("relaxOverrides", normalized);
                }
            }
            if (cmd.willingToPayMore() != null) {
                canonical.put("willingToPayMore", cmd.willingToPayMore());
            }
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(objectMapper.writeValueAsBytes(canonical));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException("幂等请求指纹计算失败", e);
        }
    }
}
