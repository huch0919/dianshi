package com.dianshi.matching.credit;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.dianshi.matching.score.ScoredCandidate;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 积分权益消费者（T108，FR-009/FR-027、宪法 III/VI）。
 * <p>
 * 消费 {@code CREDIT_BENEFIT_APPLIED} 事件，仅用于「曝光配额」与「派单优先级」两件事：
 * <ul>
 *   <li><b>曝光配额</b>：{@link #applyExposureQuota} 在保持名次的前提下限制曝光条数，
 *       配额用尽的教师不再出现在曝光位；</li>
 *   <li><b>派单优先级</b>：{@link #orderDispatchQueue} 只调整派单队列顺序；</li>
 *   <li><b>不进入排序分</b>：两条路径都只做「过滤 / 重排」，绝不修改 {@link ScoredCandidate#totalScore()}
 *       或六项特征，因此排序名次与可解释字段完全不受积分影响——信用分只通过打分器的 CREDIT 特征参与排序。</li>
 * </ul>
 */
@Component
public class BenefitConsumer {

    /** 无权益时的默认派单优先级（与 credit_snapshot 缺省一致：2）。 */
    static final int DEFAULT_PRIORITY_LEVEL = 2;

    private static final String ITEM_EXPOSURE_QUOTA = "EXPOSURE_QUOTA";
    private static final String ITEM_PRIORITY_BOOST = "PRIORITY_BOOST";

    private final ObjectMapper objectMapper;
    private final Clock clock;

    /** 曝光配额剩余次数（按教师业务编号聚合）。 */
    private final Map<String, Integer> exposureRemaining = new ConcurrentHashMap<>();
    /** 曝光配额到期时间。 */
    private final Map<String, Instant> exposureExpiresAt = new ConcurrentHashMap<>();
    /** 派单优先级（1 最高–3 最低）。 */
    private final Map<String, Integer> priorityLevel = new ConcurrentHashMap<>();
    /** 派单优先级到期时间。 */
    private final Map<String, Instant> priorityExpiresAt = new ConcurrentHashMap<>();

    @Autowired
    public BenefitConsumer(ObjectMapper objectMapper) {
        this(objectMapper, Clock.systemUTC());
    }

    BenefitConsumer(ObjectMapper objectMapper, Clock clock) {
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * 消费权益生效事件（由 outbox 中继投递）。
     *
     * @param payload JSON：{@code redemptionNo/teacherNo/itemType/benefitValue/effectiveFrom/expiresAt}
     */
    public void consume(String payload) {
        try {
            consume(objectMapper.readTree(payload));
        } catch (Exception ex) {
            throw new IllegalArgumentException("权益事件解析失败", ex);
        }
    }

    /** 消费权益生效事件（已解析 JSON）。 */
    public void consume(JsonNode event) {
        String teacherNo = textOrNull(event, "teacherNo");
        String itemType = textOrNull(event, "itemType");
        String benefitValue = textOrNull(event, "benefitValue");
        Instant expiresAt = instantOrNull(event, "expiresAt");
        if (teacherNo == null || itemType == null) {
            return;
        }
        switch (itemType) {
            case ITEM_EXPOSURE_QUOTA -> {
                exposureRemaining.put(teacherNo, parseInt(benefitValue, 0));
                if (expiresAt != null) {
                    exposureExpiresAt.put(teacherNo, expiresAt);
                } else {
                    exposureExpiresAt.remove(teacherNo);
                }
            }
            case ITEM_PRIORITY_BOOST -> {
                priorityLevel.put(teacherNo, parseInt(benefitValue, 1));
                if (expiresAt != null) {
                    priorityExpiresAt.put(teacherNo, expiresAt);
                } else {
                    priorityExpiresAt.remove(teacherNo);
                }
            }
            default -> {
                // FEE_TIER 由 settlement 读取档位，matching 不消费（不得进入排序分）
            }
        }
    }

    /**
     * 按曝光配额过滤候选：保持原有名次，仅移除配额已用尽的教师。
     * <p>
     * 未持有曝光权益（或权益已到期）的教师不受本方法限制；有权益者每次曝光消耗一次配额。
     *
     * @param ranked 已按排序分排好的候选（顺序即曝光名次）
     * @return 允许曝光的候选（顺序与分数均不变）
     */
    public List<ScoredCandidate> applyExposureQuota(List<ScoredCandidate> ranked) {
        Instant now = Instant.now(clock);
        List<ScoredCandidate> exposed = new ArrayList<>(ranked.size());
        for (ScoredCandidate candidate : ranked) {
            String teacherNo = candidate.teacher().teacherNo();
            if (!active(exposureExpiresAt.get(teacherNo), now)) {
                exposed.add(candidate);
                continue;
            }
            int remaining = exposureRemaining.getOrDefault(teacherNo, 0);
            if (remaining > 0) {
                exposureRemaining.put(teacherNo, remaining - 1);
                exposed.add(candidate);
            }
            // 配额用尽：不出现在曝光位
        }
        return exposed;
    }

    /**
     * 按派单优先级排序队列：优先级数字小者靠前（1 最高），同级保持原入队顺序。
     * <p>
     * 只重排队列，不修改任何分值与可解释字段。
     *
     * @param queue 原派单队列
     * @return 调整顺序后的队列
     */
    public List<ScoredCandidate> orderDispatchQueue(List<ScoredCandidate> queue) {
        Instant now = Instant.now(clock);
        return queue.stream()
                .sorted(Comparator.comparingInt(candidate -> priorityOf(candidate.teacher().teacherNo(), now)))
                .toList();
    }

    private int priorityOf(String teacherNo, Instant now) {
        Instant expiresAt = priorityExpiresAt.get(teacherNo);
        if (!active(expiresAt, now)) {
            return DEFAULT_PRIORITY_LEVEL;
        }
        return priorityLevel.getOrDefault(teacherNo, DEFAULT_PRIORITY_LEVEL);
    }

    private static boolean active(Instant expiresAt, Instant now) {
        return expiresAt != null && expiresAt.isAfter(now);
    }

    private static String textOrNull(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static Instant instantOrNull(JsonNode node, String field) {
        String value = textOrNull(node, field);
        return value == null || value.isBlank() ? null : Instant.parse(value);
    }

    private static int parseInt(String value, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
