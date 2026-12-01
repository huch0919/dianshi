package com.dianshi.catalog.verify;

import java.util.List;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.audit.AuditOutcome;
import com.dianshi.common.error.ApiResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 运营审核流接口（/v1/ops/** 由 AuthInterceptor 强制 OPS 角色，无需额外注解）。
 */
@RestController
@RequestMapping("/v1/ops/verify")
public class VerifyReviewController {

    private final ApplicationQueryService applicationQueryService;
    private final VerifyReviewService verifyReviewService;

    public VerifyReviewController(ApplicationQueryService applicationQueryService,
                                  VerifyReviewService verifyReviewService) {
        this.applicationQueryService = applicationQueryService;
        this.verifyReviewService = verifyReviewService;
    }

    public record RejectRequest(List<String> reasons) {
    }

    @GetMapping("/applications")
    public ApiResult<List<ApplicationView>> listApplications(
            @RequestParam(defaultValue = "PENDING") String status) {
        return ApiResult.ok(applicationQueryService.listByStatus(status));
    }

    @PostMapping("/applications/{applicationNo}/approve")
    public ApiResult<ApplicationView> approve(@PathVariable String applicationNo) {
        AuditOutcome<ApplicationView> outcome = verifyReviewService.approve(applicationNo,
                AuditContext.actorAccountId());
        return ApiResult.ok(outcome.data());
    }

    @PostMapping("/applications/{applicationNo}/reject")
    public ApiResult<ApplicationView> reject(@PathVariable String applicationNo,
                                             @RequestBody RejectRequest request) {
        List<String> reasons = request == null || request.reasons() == null ? List.of() : request.reasons();
        AuditOutcome<ApplicationView> outcome = verifyReviewService.reject(applicationNo, reasons,
                AuditContext.actorAccountId());
        return ApiResult.ok(outcome.data());
    }
}
