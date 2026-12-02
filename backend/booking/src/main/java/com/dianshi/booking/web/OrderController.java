package com.dianshi.booking.web;

import com.dianshi.booking.app.OrderService;
import com.dianshi.booking.app.OrderView;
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
 * 家长端订单接口（契约 /v1/orders/**）：下单 201、详情 200。
 * createOrder 返回 {@code AuditOutcome<OrderView>}（@Audited 留痕），此处解包 .data()
 * （参照 VerifyReviewController/MatchController 模式）。
 */
@RestController
@RequestMapping("/v1/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /** 购买课时包，资金进入第三方托管（契约 POST /v1/orders，201）。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<OrderView> createOrder(@RequestBody OrderCreateCommand command) {
        try {
            return ApiResult.ok(orderService.createOrder(currentAccountId(), command).data());
        } catch (BusinessException e) {
            // 业务异常（400/403/404/409 价格已变化或教师不可接单等）交由全局异常处理器按契约映射
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("下单失败", e);
        }
    }

    /** 订单详情（GET 实现超集：成交快照 + 托管流水）。 */
    @GetMapping("/{orderNo}")
    public ApiResult<OrderView> getOrder(@PathVariable String orderNo) {
        return ApiResult.ok(orderService.getOrder(orderNo, currentAccountId()));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }
}
