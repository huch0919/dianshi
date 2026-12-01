package com.dianshi.catalog.verify;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 教师端入驻申请查询（/v1/teacher/** 由 AuthInterceptor 强制 TEACHER 角色）。
 * 当前账号取自 {@link AuditContext}——AuthInterceptor 已把 principal 写入，
 * 由此避免 catalog 对 identity 模块的编译期依赖。
 */
@RestController
@RequestMapping("/v1/teacher/applications")
public class TeacherApplicationController {

    private final ApplicationQueryService applicationQueryService;
    private final ApplicationService applicationService;

    public TeacherApplicationController(ApplicationQueryService applicationQueryService,
                                        ApplicationService applicationService) {
        this.applicationQueryService = applicationQueryService;
        this.applicationService = applicationService;
    }

    @GetMapping("/{applicationNo}")
    public ApiResult<ApplicationView> getApplication(@PathVariable String applicationNo) {
        return ApiResult.ok(applicationQueryService.getOwn(applicationNo, currentAccountId()));
    }

    /**
     * 提交入驻申请（契约 POST /v1/teacher/applications，201）。
     * 幂等键 application:{accountId}:submit 由 ApplicationService 基于 Idempotency-Key 请求头+摘要保证。
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<ApplicationView> submitApplication(@RequestBody ApplicationSubmitCommand command) {
        return ApiResult.ok(applicationService.submit(currentAccountId(), command));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }
}
