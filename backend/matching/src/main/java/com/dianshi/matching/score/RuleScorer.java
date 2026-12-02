package com.dianshi.matching.score;

import java.time.LocalTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.dianshi.catalog.domain.Teacher;
import com.dianshi.demand.demand.DemandProfile;
import org.springframework.stereotype.Component;

/**
 * 六特征规则打分器（T034）。contribution_i = round(weight_i × score_i)，
 * totalScore = Σ contribution_i（0–10000 整数标尺，避免浮点）。
 * <p>
 * 输入的 demand 为应用层按 relaxOverrides 派生的<b>有效</b>需求档案（本类不感知
 * 改写来源，也不落库）。evidence 必含可核对数字（如「科目交集 1/1」「距离 820m ≤
 * 半径 3000m」「信用分 720 → 0.60 × 1500bps = 900」）。
 */
@Component
public class RuleScorer {

    /** CREDIT 线性映射：score = clamp((credit − 300) / 700, 0, 1)。 */
    static final int CREDIT_FLOOR = 300;
    static final int CREDIT_SPAN = 700;

    /** 六项打分，返回贡献度求和即总分的候选快照。 */
    public ScoredCandidate score(DemandProfile demand, Teacher teacher, Integer distanceMeters) {
        ColdStartPolicy.ColdStart coldStart = ColdStartPolicy.apply(teacher);
        List<FeatureScore> features = List.of(
                subject(demand, teacher),
                time(demand, teacher),
                location(demand, teacher, distanceMeters),
                style(demand, teacher),
                similarEffect(coldStart),
                credit(teacher));
        int totalScore = features.stream().mapToInt(FeatureScore::contribution).sum();
        return new ScoredCandidate(teacher, distanceMeters, totalScore, coldStart.coldStart(), features);
    }

    // ---------------------------------------------------------------- features

    /** SUBJECT：|teacher.subjectCodes ∩ weakSubjects| ÷ |weakSubjects|。 */
    private FeatureScore subject(DemandProfile demand, Teacher teacher) {
        Set<String> weakSubjects = distinctOf(demand.weakSubjects());
        int denominator = Math.max(1, weakSubjects.size());
        Set<String> teacherSubjects = distinctOf(teacher.subjectCodes());
        Set<String> matched = weakSubjects.stream().filter(teacherSubjects::contains)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        double score = (double) matched.size() / denominator;
        int contribution = contribution(FeatureCode.SUBJECT, score);
        String evidence = "科目交集 " + matched.size() + "/" + denominator
                + (matched.isEmpty() ? "" : "（" + String.join("、", matched) + "）")
                + " → " + format(score) + " × " + WeightConfig.weight(FeatureCode.SUBJECT) + "bps = "
                + contribution;
        return new FeatureScore(FeatureCode.SUBJECT, score, contribution, evidence);
    }

    /**
     * TIME：demand.timeSlots 中与 teacher.availability 有「同 dayOfWeek 且时间窗相交」
     * 的比例；timeSlots 为空取中性分 0.5。
     */
    private FeatureScore time(DemandProfile demand, Teacher teacher) {
        List<Map<String, Object>> slots = demand.timeSlots() == null ? List.of() : demand.timeSlots();
        int weight = WeightConfig.weight(FeatureCode.TIME);
        if (slots.isEmpty()) {
            return new FeatureScore(FeatureCode.TIME, 0.5, contribution(FeatureCode.TIME, 0.5),
                    "需求未填可上课时段 → 中性分 0.5 × " + weight + "bps = "
                            + contribution(FeatureCode.TIME, 0.5));
        }
        List<Map<String, Object>> availability = teacher.availability() == null ? List.of() : teacher.availability();
        int matched = 0;
        for (Map<String, Object> slot : slots) {
            if (availability.stream().anyMatch(window -> overlaps(slot, window))) {
                matched++;
            }
        }
        double score = (double) matched / slots.size();
        return new FeatureScore(FeatureCode.TIME, score, contribution(FeatureCode.TIME, score),
                "时段交集 " + matched + "/" + slots.size() + " → " + format(score) + " × " + weight
                        + "bps = " + contribution(FeatureCode.TIME, score));
    }

    /**
     * LOCATION：ONLINE → teacher.onlineEnabled ? 1 : 0；OFFLINE → distance ≤ radiusM 时
     * 1 − 0.5×distance/radiusM，超半径 0，无距离信息 0.5；EITHER 取中性分 0.5。
     * 教师 radiusM 为空视为不限半径（有距离即覆盖）。
     */
    private FeatureScore location(DemandProfile demand, Teacher teacher, Integer distanceMeters) {
        int weight = WeightConfig.weight(FeatureCode.LOCATION);
        String mode = demand.mode();
        double score;
        String detail;
        if ("ONLINE".equals(mode)) {
            boolean enabled = Boolean.TRUE.equals(teacher.onlineEnabled());
            score = enabled ? 1.0 : 0.0;
            detail = "线上模式，教师" + (enabled ? "支持" : "不支持") + "线上授课 → " + format(score);
        } else if ("OFFLINE".equals(mode)) {
            if (distanceMeters == null) {
                score = 0.5;
                detail = "线下模式但缺少距离信息 → 中性分 " + format(score);
            } else {
                Integer radius = teacher.radiusM();
                if (radius == null) {
                    score = 1.0;
                    detail = "距离 " + distanceMeters + "m，教师不限服务半径（全额覆盖）→ " + format(score);
                } else if (distanceMeters <= radius) {
                    score = 1.0 - 0.5 * distanceMeters / radius;
                    detail = "距离 " + distanceMeters + "m ≤ 半径 " + radius + "m → " + format(score);
                } else {
                    score = 0.0;
                    detail = "距离 " + distanceMeters + "m > 半径 " + radius + "m → " + format(score);
                }
            }
        } else {
            score = 0.5;
            detail = "双模式需求（" + (mode == null ? "EITHER" : mode) + "），位置特征取中性分 " + format(score);
        }
        return new FeatureScore(FeatureCode.LOCATION, score, contribution(FeatureCode.LOCATION, score),
                detail + " × " + weight + "bps = " + contribution(FeatureCode.LOCATION, score));
    }

    /** STYLE：|styleTags ∩ personalityTags| ÷ max(1, |personalityTags|)；tags 为空取中性分 0.5。 */
    private FeatureScore style(DemandProfile demand, Teacher teacher) {
        Set<String> tags = distinctOf(demand.personalityTags());
        int weight = WeightConfig.weight(FeatureCode.STYLE);
        if (tags.isEmpty()) {
            return new FeatureScore(FeatureCode.STYLE, 0.5, contribution(FeatureCode.STYLE, 0.5),
                    "需求未填性格标签 → 中性分 0.5 × " + weight + "bps = "
                            + contribution(FeatureCode.STYLE, 0.5));
        }
        Set<String> teacherStyles = distinctOf(teacher.styleTags());
        int matched = (int) tags.stream().filter(teacherStyles::contains).count();
        double score = (double) matched / tags.size();
        return new FeatureScore(FeatureCode.STYLE, score, contribution(FeatureCode.STYLE, score),
                "风格交集 " + matched + "/" + tags.size() + " → " + format(score) + " × " + weight
                        + "bps = " + contribution(FeatureCode.STYLE, score));
    }

    /** SIMILAR_EFFECT：M2 无履约数据，经 ColdStartPolicy 恒取中性分。 */
    private FeatureScore similarEffect(ColdStartPolicy.ColdStart coldStart) {
        double score = coldStart.neutralScore();
        return new FeatureScore(FeatureCode.SIMILAR_EFFECT, score, contribution(FeatureCode.SIMILAR_EFFECT, score),
                "M2 暂无履约效果数据，取中性分 " + format(score) + " × "
                        + WeightConfig.weight(FeatureCode.SIMILAR_EFFECT) + "bps = "
                        + contribution(FeatureCode.SIMILAR_EFFECT, score));
    }

    /** CREDIT：credit_score_used = teacher.creditScore，score = clamp((credit − 300)/700, 0, 1)。 */
    private FeatureScore credit(Teacher teacher) {
        int creditScore = teacher.creditScore() == null ? 0 : teacher.creditScore();
        double score = Math.max(0.0, Math.min(1.0, (creditScore - CREDIT_FLOOR) / (double) CREDIT_SPAN));
        int weight = WeightConfig.weight(FeatureCode.CREDIT);
        int contribution = contribution(FeatureCode.CREDIT, score);
        return new FeatureScore(FeatureCode.CREDIT, score, contribution,
                "信用分 " + creditScore + " → " + format(score) + " × " + weight + "bps = " + contribution);
    }

    // ---------------------------------------------------------------- helpers

    private static int contribution(FeatureCode code, double score) {
        return (int) Math.round(WeightConfig.weight(code) * score);
    }

    private static String format(double score) {
        return String.format("%.2f", score);
    }

    private static Set<String> distinctOf(List<String> values) {
        if (values == null) {
            return Set.of();
        }
        return values.stream().filter(value -> value != null && !value.isBlank())
                .map(String::trim).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /** 同 dayOfWeek 且时间窗相交（08:00-10:00 与 09:00-11:00 相交）。 */
    private static boolean overlaps(Map<String, Object> a, Map<String, Object> b) {
        Integer dayA = dayOfWeek(a);
        Integer dayB = dayOfWeek(b);
        if (dayA == null || dayB == null || dayA.intValue() != dayB.intValue()) {
            return false;
        }
        String aStart = text(a.get("startTime"));
        String aEnd = text(a.get("endTime"));
        String bStart = text(b.get("startTime"));
        String bEnd = text(b.get("endTime"));
        if (aStart == null || aEnd == null || bStart == null || bEnd == null) {
            return false;
        }
        Integer aStartMin = minutes(aStart);
        Integer aEndMin = minutes(aEnd);
        Integer bStartMin = minutes(bStart);
        Integer bEndMin = minutes(bEnd);
        if (aStartMin == null || aEndMin == null || bStartMin == null || bEndMin == null) {
            // 非 HH:mm 文本：退化为字典序比较（零填充格式下语义一致）
            return aStart.compareTo(bEnd) < 0 && bStart.compareTo(aEnd) < 0;
        }
        return aStartMin < bEndMin && bStartMin < aEndMin;
    }

    private static Integer dayOfWeek(Map<String, Object> slot) {
        Object value = slot.get("dayOfWeek");
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            try {
                return Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value).trim();
    }

    private static Integer minutes(String time) {
        try {
            LocalTime parsed = LocalTime.parse(time);
            return parsed.getHour() * 60 + parsed.getMinute();
        } catch (Exception ignored) {
            return null;
        }
    }
}
