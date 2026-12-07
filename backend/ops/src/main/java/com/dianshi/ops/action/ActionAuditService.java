package com.dianshi.ops.action;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Service;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 处置动作审计与双人复核（T087，risk S6、FR-040）。
 * <ul>
 *   <li>处置理由必填；</li>
 *   <li>降权（DOWNWEIGHT）提交即生效；<b>冻结/清退必须双人复核</b>：
 *       单账号提交只落在 {@code PENDING_REVIEW}，不改变账号状态；</li>
 *   <li>复核人不得与提交人相同（403）；</li>
 *   <li>提交与复核各写一条 {@code audit_log}（共两条）。</li>
 * </ul>
 */
@Service
public class ActionAuditService {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final String ACTOR_ROLE = "OPS";

    private final AccountActionRepository repository;
    private final AccountStatePort accountStatePort;
    private final AuditLogWriter auditLogWriter;
    private final ObjectMapper objectMapper;

    public ActionAuditService(AccountActionRepository repository,
                              AccountStatePort accountStatePort,
                              AuditLogWriter auditLogWriter,
                              ObjectMapper objectMapper) {
        this.repository = repository;
        this.accountStatePort = accountStatePort;
        this.auditLogWriter = auditLogWriter;
        this.objectMapper = objectMapper;
    }

    /**
     * 提交处置请求。
     *
     * @param targetNo    目标业务编号
     * @param actionType  动作类型
     * @param reason      理由（必填）
     * @param requesterId 提交人账号
     * @return 处置单（冻结/清退为 PENDING_REVIEW，降权为 APPROVED 并立即生效）
     */
    public AccountAction submit(String targetNo, AccountAction.ActionType actionType,
                                String reason, long requesterId) {
        if (targetNo == null || targetNo.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少处置目标");
        }
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "处置必须填写理由");
        }
        Instant now = Instant.now();
        AccountAction.Status status = actionType.requiresDualReview()
                ? AccountAction.Status.PENDING_REVIEW
                : AccountAction.Status.APPROVED;
        AccountAction action = repository.save(new AccountAction(
                null, nextActionNo(), targetNo, actionType, status, reason,
                requesterId, null, now, null));

        if (status == AccountAction.Status.APPROVED) {
            accountStatePort.apply(targetNo, actionType);
        }
        appendAudit("OPS_ACTION_SUBMITTED", targetNo, requesterId, action, "提交处置请求");
        return action;
    }

    /**
     * 复核（仅冻结/清退需要）。
     *
     * @param actionNo   处置单号
     * @param reviewerId 复核人账号（必须与提交人不同）
     * @param approved   是否通过
     * @return 复核后的处置单
     */
    public AccountAction review(String actionNo, long reviewerId, boolean approved) {
        AccountAction action = repository.findByActionNo(actionNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "处置单不存在：" + actionNo));
        if (action.requesterId() == reviewerId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "双人复核：复核人不能为提交人本人");
        }
        if (action.status() != AccountAction.Status.PENDING_REVIEW) {
            throw new BusinessException(ErrorCode.CONFLICT, "该处置单已完成复核");
        }
        Instant now = Instant.now();
        AccountAction.Status status = approved
                ? AccountAction.Status.APPROVED
                : AccountAction.Status.REJECTED;
        repository.markReviewed(actionNo, status, reviewerId, now);
        if (approved) {
            accountStatePort.apply(action.targetNo(), action.actionType());
        }
        AccountAction reviewed = new AccountAction(action.id(), action.actionNo(), action.targetNo(),
                action.actionType(), status, action.reason(), action.requesterId(), reviewerId,
                action.createdAt(), now);
        appendAudit("OPS_ACTION_APPROVED", action.targetNo(), reviewerId, reviewed,
                approved ? "复核通过并生效" : "复核驳回");
        return reviewed;
    }

    private void appendAudit(String auditAction, String targetNo, long actorId,
                             AccountAction action, String reason) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("action_no", action.actionNo());
        after.put("action_type", action.actionType().name());
        after.put("status", action.status().name());
        after.put("requester_id", action.requesterId());
        after.put("reviewer_id", action.reviewerId());
        after.put("reason", action.reason());
        try {
            auditLogWriter.append(actorId, ACTOR_ROLE, auditAction, targetNo, null,
                    objectMapper.writeValueAsString(after), reason);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "处置审计序列化失败", ex);
        }
    }

    private static String nextActionNo() {
        return "ACT" + STAMP.format(Instant.now()) + ThreadLocalRandom.current().nextInt(1000, 9999);
    }
}
