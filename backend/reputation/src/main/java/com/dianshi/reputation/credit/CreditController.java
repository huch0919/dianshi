package com.dianshi.reputation.credit;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 教师信用与积分接口（契约 /v1/teacher/credit/**，T106）：
 * 可兑换权益（严格三值白名单）、兑换记录、积分来源与兑换提交。
 */
@RestController
@RequestMapping("/v1/teacher/credit")
public class CreditController {

    private final CreditRedemptionService redemptionService;
    private final CreditLedgerRepository ledgerRepository;
    private final TeacherIdentityPort teacherIdentityPort;

    public CreditController(CreditRedemptionService redemptionService,
                            CreditLedgerRepository ledgerRepository,
                            TeacherIdentityPort teacherIdentityPort) {
        this.redemptionService = redemptionService;
        this.ledgerRepository = ledgerRepository;
        this.teacherIdentityPort = teacherIdentityPort;
    }

    /** 可兑换权益与历史记录。 */
    @GetMapping("/redemptions")
    public ApiResult<Map<String, Object>> listRedemptions() {
        TeacherIdentityPort.TeacherIdentity teacher = currentTeacher();
        Instant now = Instant.now();
        List<Map<String, Object>> items = List.of(
                item(CreditRedemption.ItemType.EXPOSURE_QUOTA, teacher.teacherId(), now),
                item(CreditRedemption.ItemType.PRIORITY_BOOST, teacher.teacherId(), now),
                item(CreditRedemption.ItemType.FEE_TIER, teacher.teacherId(), now));
        List<Map<String, Object>> history = redemptionService.history(teacher.teacherId()).stream()
                .map(this::historyItem)
                .toList();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("availablePoints", redemptionService.availablePoints(teacher.teacherId(), now));
        body.put("items", items);
        body.put("history", history);
        return ApiResult.ok(body);
    }

    /** 积分来源明细。 */
    @GetMapping("/sources")
    public ApiResult<List<Map<String, Object>>> listSources() {
        TeacherIdentityPort.TeacherIdentity teacher = currentTeacher();
        List<Map<String, Object>> sources = ledgerRepository
                .findEventsByTeacher(teacher.teacherId(), Instant.EPOCH, Instant.now()).stream()
                .map(event -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("eventType", event.eventType().name());
                    item.put("sourceNo", event.sourceNo());
                    item.put("delta", event.delta());
                    item.put("occurredAt", event.occurredAt());
                    return item;
                })
                .toList();
        return ApiResult.ok(sources);
    }

    /** 兑换权益（201）；白名单外取值 422 CREDIT_ITEM_NOT_ALLOWED。 */
    @PostMapping("/redemptions")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<CreditRedemption> redeem(
            @RequestBody CreditRedemptionService.CreditRedemptionRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        TeacherIdentityPort.TeacherIdentity teacher = currentTeacher();
        return ApiResult.ok(redemptionService.redeem(teacher.teacherNo(), teacher.teacherId(),
                request, idempotencyKey, Instant.now()));
    }

    private Map<String, Object> item(CreditRedemption.ItemType type, long teacherId, Instant now) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("itemType", type.name());
        item.put("costPoints", type.costPoints());
        item.put("description", type.description());
        item.put("redeemable", true);
        return item;
    }

    private Map<String, Object> historyItem(CreditRedemption redemption) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("redemptionNo", redemption.redemptionNo());
        item.put("itemType", redemption.itemType().name());
        item.put("costPoints", redemption.costPoints());
        item.put("benefitValue", redemption.benefitValue());
        item.put("status", redemption.status().name());
        item.put("effectiveFrom", redemption.effectiveFrom());
        item.put("expiresAt", redemption.expiresAt());
        return item;
    }

    private TeacherIdentityPort.TeacherIdentity currentTeacher() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return teacherIdentityPort.byAccountId(accountId)
                .orElseThrow(() -> new BusinessException(ErrorCode.FORBIDDEN, "当前账号不是教师"));
    }
}
