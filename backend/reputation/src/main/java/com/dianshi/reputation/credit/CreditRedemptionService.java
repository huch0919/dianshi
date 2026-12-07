package com.dianshi.reputation.credit;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.IdempotencyEngine;
import com.dianshi.common.mq.OutboxPublisher;

/**
 * 积分兑换服务（T106，FR-027、宪法 VI）。
 * <ul>
 *   <li><b>白名单</b>：{@code itemType} 仅接受 EXPOSURE_QUOTA / PRIORITY_BOOST / FEE_TIER，
 *       其它取值（如 CASH）返回 {@code 422 CREDIT_ITEM_NOT_ALLOWED}，不扣分；</li>
 *   <li><b>余额校验</b>：可用积分 = 当前分值 − Σ已消耗；不足返回 {@code 409 CREDIT_INSUFFICIENT} 且不扣减；</li>
 *   <li><b>同类唯一</b>：同一权益生效期内重复兑换返回 {@code 409 CREDIT_ITEM_ACTIVE}；</li>
 *   <li><b>幂等</b>：键 {@code teacherNo:redeem:{itemType}:{requestId}}，重复请求重放首次结果；</li>
 *   <li><b>只产权益</b>：只写 {@code credit_redemption} 并发权益生效事件，绝不写入资金表。</li>
 * </ul>
 */
@Service
public class CreditRedemptionService {

    /** 权益生效事件类型（由 matching 消费配额与优先级；进入 notify 主题）。 */
    public static final String EVENT_BENEFIT_APPLIED = "CREDIT_BENEFIT_APPLIED";

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private final CreditLedger creditLedger;
    private final CreditLedgerRepository ledgerRepository;
    private final CreditRedemptionRepository redemptionRepository;
    private final IdempotencyEngine idempotencyEngine;
    private final OutboxPublisher outboxPublisher;

    public CreditRedemptionService(CreditLedger creditLedger,
                                   CreditLedgerRepository ledgerRepository,
                                   CreditRedemptionRepository redemptionRepository,
                                   IdempotencyEngine idempotencyEngine,
                                   OutboxPublisher outboxPublisher) {
        this.creditLedger = creditLedger;
        this.ledgerRepository = ledgerRepository;
        this.redemptionRepository = redemptionRepository;
        this.idempotencyEngine = idempotencyEngine;
        this.outboxPublisher = outboxPublisher;
    }

    /**
     * 兑换权益。
     *
     * @param teacherNo 教师业务编号（幂等键与事件聚合号）
     * @param teacherId 教师 id
     * @param request   兑换请求（itemType 字符串，便于拒绝白名单外取值）
     * @param requestId 调用方透传的幂等键（Idempotency-Key 请求头）
     * @param now       当前时间
     * @return 已落库兑换记录（含兑换后剩余积分）
     */
    public CreditRedemption redeem(String teacherNo, long teacherId,
                                   CreditRedemptionRequest request, String requestId, Instant now) {
        CreditRedemption.ItemType itemType = parseItemType(request);
        if (requestId == null || requestId.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少 Idempotency-Key 请求头");
        }
        String fullKey = teacherNo + ":redeem:" + itemType.name() + ":" + requestId;
        String requestHash = sha256(teacherNo + "|" + itemType.name());

        try {
            return idempotencyEngine.execute(fullKey, "CREDIT_REDEEM", requestHash,
                    CreditRedemption.class, () -> doRedeem(teacherNo, teacherId, itemType, now));
        } catch (BusinessException e) {
            throw e;
        } catch (Throwable failure) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "积分兑换失败", failure);
        }
    }

    /** 当前可用积分（分值 − Σ已消耗，下限 0）。 */
    public int availablePoints(long teacherId, Instant now) {
        return Math.max(0, creditLedger.replayScoreAt(teacherId, now) - redemptionRepository.sumCostPoints(teacherId));
    }

    /** 兑换历史（按生效时间倒序）。 */
    public List<CreditRedemption> history(long teacherId) {
        return redemptionRepository.findByTeacher(teacherId);
    }

    private CreditRedemption doRedeem(String teacherNo, long teacherId,
                                      CreditRedemption.ItemType itemType, Instant now) {
        // 过期记录先落 EXPIRED，保证「生效期内」语义不阻断新的兑换
        redemptionRepository.expireStale(teacherId, itemType, now);
        if (redemptionRepository.findActive(teacherId, itemType, now).isPresent()) {
            throw new BusinessException(ErrorCode.CREDIT_ITEM_ACTIVE, "同类权益生效期内已兑换：" + itemType);
        }

        int score = creditLedger.replayScoreAt(teacherId, now);
        int consumed = redemptionRepository.sumCostPoints(teacherId);
        int available = Math.max(0, score - consumed);
        int cost = itemType.costPoints();
        if (available < cost) {
            throw new BusinessException(ErrorCode.CREDIT_INSUFFICIENT,
                    "可用积分不足：可用 " + available + "，需要 " + cost);
        }

        CreditSnapshot snapshot = ledgerRepository.findLatestSnapshot(teacherId, now).orElse(null);
        CreditRedemption redemption = new CreditRedemption(
                null,
                nextRedemptionNo(),
                teacherId,
                itemType,
                cost,
                snapshot == null ? null : snapshot.id(),
                itemType.benefitValue(snapshot),
                CreditRedemption.Status.APPLIED,
                now,
                itemType.expiresAt(now),
                null);

        CreditRedemption saved;
        try {
            saved = redemptionRepository.save(redemption);
        } catch (DuplicateKeyException conflict) {
            // uk_active_item 兜底并发重复兑换
            throw new BusinessException(ErrorCode.CREDIT_ITEM_ACTIVE, "同类权益生效期内已兑换：" + itemType);
        }

        publishBenefitApplied(teacherNo, saved);
        return saved.withRemainingPoints(score - consumed - cost);
    }

    private void publishBenefitApplied(String teacherNo, CreditRedemption redemption) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("redemptionNo", redemption.redemptionNo());
        payload.put("teacherNo", teacherNo);
        payload.put("teacherId", redemption.teacherId());
        payload.put("itemType", redemption.itemType().name());
        payload.put("benefitValue", redemption.benefitValue());
        payload.put("effectiveFrom", redemption.effectiveFrom().toString());
        payload.put("expiresAt", redemption.expiresAt() == null ? null : redemption.expiresAt().toString());
        outboxPublisher.publish(EVENT_BENEFIT_APPLIED, teacherNo, payload);
    }

    private static CreditRedemption.ItemType parseItemType(CreditRedemptionRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.CREDIT_ITEM_NOT_ALLOWED, "缺少 itemType");
        }
        return CreditRedemption.ItemType.parse(request.itemType())
                .orElseThrow(() -> new BusinessException(ErrorCode.CREDIT_ITEM_NOT_ALLOWED,
                        "权益类型不在白名单：" + request.itemType()));
    }

    private static String nextRedemptionNo() {
        return "CR" + STAMP.format(Instant.now()) + ThreadLocalRandom.current().nextInt(100000, 999999);
    }

    private static String sha256(String canonical) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "SHA-256 不可用", ex);
        }
    }

    /** 兑换请求体（契约 POST /v1/teacher/credit/redemptions）。 */
    public record CreditRedemptionRequest(String itemType) {
    }
}
