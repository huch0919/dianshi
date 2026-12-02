package com.dianshi.matching.web;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.matching.MatchApplicationService;
import com.dianshi.matching.MatchCommand;
import com.dianshi.matching.MatchResponse;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 家长端匹配接口（/v1/matches/** 由 AuthInterceptor 强制 GUARDIAN 角色）。
 * 候选不足 409（InsufficientTeachers + relaxable）由 GlobalExceptionHandler 的
 * DetailBusinessException 处理器平铺响应。
 */
@RestController
@RequestMapping("/v1/matches")
public class MatchController {

    private final MatchApplicationService matchService;

    public MatchController(MatchApplicationService matchService) {
        this.matchService = matchService;
    }

    /** 发起匹配（契约 POST /v1/matches，200）。 */
    @PostMapping
    public ApiResult<MatchResponse> createMatch(@RequestBody MatchCommand command) {
        try {
            return ApiResult.ok(matchService.executeMatch(currentAccountId(), command).data());
        } catch (BusinessException e) {
            // 业务异常（NOT_FOUND/FORBIDDEN/409 候选不足等）交由全局异常处理器按契约映射
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("匹配执行失败", e);
        }
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }
}
