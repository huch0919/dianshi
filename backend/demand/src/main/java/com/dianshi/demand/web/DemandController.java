package com.dianshi.demand.web;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.demand.demand.DemandService;
import com.dianshi.demand.demand.DemandSummary;
import com.dianshi.demand.demand.DemandView;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 家长端建档接口（/v1/demands/** 由 AuthInterceptor 强制 GUARDIAN 角色）。
 * 当前账号取自 {@link AuditContext}——AuthInterceptor 已把 principal 写入，
 * 由此避免 demand 对 identity auth 包的编译期依赖（参照 catalog TeacherApplicationController）。
 */
@RestController
@RequestMapping("/v1/demands")
public class DemandController {

    private final DemandService demandService;

    public DemandController(DemandService demandService) {
        this.demandService = demandService;
    }

    /** 为孩子创建需求档案（契约 POST /v1/demands，201）。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<DemandView> createDemand(@RequestBody DemandCreateCommand command) {
        return ApiResult.ok(demandService.createDemand(currentAccountId(), command));
    }

    /** 修改需求档案，生成新版本并保留旧版本（契约 PUT /v1/demands/{demandNo}，200）。 */
    @PutMapping("/{demandNo}")
    public ApiResult<DemandView> updateDemand(@PathVariable String demandNo,
                                              @RequestBody DemandCreateCommand command) {
        return ApiResult.ok(demandService.updateDemand(demandNo, command));
    }

    /** 列出当前家长名下有效需求档案（只读，供匹配页选择发起）。 */
    @GetMapping
    public ApiResult<List<DemandSummary>> listDemands() {
        return ApiResult.ok(demandService.listMyDemands(currentAccountId()));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }
}
