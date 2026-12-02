package com.dianshi.booking.web;

import java.util.List;

import com.dianshi.booking.app.OrderView;
import com.dianshi.booking.app.RefundView;
import com.dianshi.booking.app.TrialService;
import com.dianshi.booking.app.TrialView;
import com.dianshi.booking.review.TrialReviewService;
import com.dianshi.booking.review.TrialReviewView;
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
 * 家长端试课接口（契约 /v1/trials/**）：预约 201、评价 201、退款 202、详情/评价列表 200。
 * 当前账号取自 {@link AuditContext}（AuthInterceptor 已写入，参照 DemandController 模式）。
 */
@RestController
@RequestMapping("/v1/trials")
public class TrialController {

    private final TrialService trialService;
    private final TrialReviewService trialReviewService;

    public TrialController(TrialService trialService, TrialReviewService trialReviewService) {
        this.trialService = trialService;
        this.trialReviewService = trialReviewService;
    }

    /** 预约一次低价试课（契约 POST /v1/trials，201）。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<TrialView> bookTrial(@RequestBody TrialBookingCommand command) {
        try {
            return ApiResult.ok(trialService.bookTrial(currentAccountId(), command));
        } catch (BusinessException e) {
            // 业务异常（404/403/409 档期冲突或优惠已用等）交由全局异常处理器按契约映射
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("试课预约失败", e);
        }
    }

    /** 试课详情（GET 实现超集，含爽约三列验收可见性）。 */
    @GetMapping("/{trialNo}")
    public ApiResult<TrialView> getTrial(@PathVariable String trialNo) {
        return ApiResult.ok(trialService.getTrial(trialNo, currentAccountId()));
    }

    /** 首课不满意退款申请（契约 POST /v1/trials/{trialNo}/refund，202）。 */
    @PostMapping("/{trialNo}/refund")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResult<RefundView> refundTrial(@PathVariable String trialNo) {
        return ApiResult.ok(trialService.refundTrial(trialNo, currentAccountId()));
    }

    /** 试课三方评价（契约 POST /v1/trials/{trialNo}/reviews，201）。 */
    @PostMapping("/{trialNo}/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<TrialReviewView> submitReview(@PathVariable String trialNo,
                                                   @RequestBody ReviewCommand command) {
        return ApiResult.ok(trialReviewService.submitReview(trialNo, command));
    }

    /** 试课评价列表（GET 实现超集：三方各自记录，任一缺失不影响其他方可见）。 */
    @GetMapping("/{trialNo}/reviews")
    public ApiResult<List<TrialReviewView>> listReviews(@PathVariable String trialNo) {
        return ApiResult.ok(trialReviewService.listByTrial(trialNo));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }
}
