package com.dianshi.booking.web;

import com.dianshi.booking.app.LessonConfirmService;
import com.dianshi.booking.app.LessonView;
import com.dianshi.booking.app.OrderDetailView;
import com.dianshi.booking.app.OrderRefundService;
import com.dianshi.booking.app.OrderService;
import com.dianshi.booking.app.OrderView;
import com.dianshi.booking.app.RefundView;
import com.dianshi.booking.app.SwitchTeacherService;
import com.dianshi.booking.statemachine.OrderStates;
import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.settlement.port.SettlementPort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 家长端订单接口（契约 /v1/orders/**）：下单 201、详情 200、消课确认 202、退费申请 202。
 * createOrder 返回 {@code AuditOutcome<OrderView>}（@Audited 留痕），此处解包 .data()
 * （参照 VerifyReviewController/MatchController 模式）。
 */
@RestController
@RequestMapping("/v1/orders")
public class OrderController {

    private final OrderService orderService;
    private final LessonConfirmService lessonConfirmService;
    private final OrderRefundService orderRefundService;
    private final SwitchTeacherService switchTeacherService;
    private final SettlementPort settlementPort;

    public OrderController(OrderService orderService,
                           LessonConfirmService lessonConfirmService,
                           OrderRefundService orderRefundService,
                           SwitchTeacherService switchTeacherService,
                           SettlementPort settlementPort) {
        this.orderService = orderService;
        this.lessonConfirmService = lessonConfirmService;
        this.orderRefundService = orderRefundService;
        this.switchTeacherService = switchTeacherService;
        this.settlementPort = settlementPort;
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

    /** 订单详情（契约 GET /v1/orders/{orderNo}，200）：OrderView 超集 + 课次消耗统计与明细。 */
    @GetMapping("/{orderNo}")
    public ApiResult<OrderDetailView> getOrder(@PathVariable String orderNo) {
        return ApiResult.ok(lessonConfirmService.getOrderDetail(orderNo, currentAccountId()));
    }

    /**
     * 确认消课（契约 POST /v1/orders/{orderNo}/lessons/{lessonNo}/confirm，202）：
     * 结算唯一触发来源；幂等键 orderNo:confirm:lessonNo，重复确认重放首次结果。
     */
    @PostMapping("/{orderNo}/lessons/{lessonNo}/confirm")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResult<LessonView> confirmLesson(@PathVariable String orderNo,
                                               @PathVariable String lessonNo,
                                               @RequestBody(required = false) String body) {
        try {
            return ApiResult.ok(lessonConfirmService.confirm(orderNo, lessonNo, body, currentAccountId()));
        } catch (BusinessException e) {
            // 409 课次状态不可确认/已进入待仲裁等交由全局异常处理器按契约映射
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("消课确认失败", e);
        }
    }

    /** 申请退费（契约 POST /v1/orders/{orderNo}/refunds，202）：仅未消课部分，待仲裁金额单独扣减。 */
    @PostMapping("/{orderNo}/refunds")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResult<RefundView> requestRefund(@PathVariable String orderNo,
                                               @RequestBody RefundCommand command) {
        return ApiResult.ok(orderRefundService.requestRefund(orderNo, command.reasonCode(), currentAccountId()));
    }

    /** 申请换师（契约 POST /v1/orders/{orderNo}/switch-teacher，202）：未消课部分退款、待仲裁单列。 */
    @PostMapping("/{orderNo}/switch-teacher")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResult<SwitchTeacherService.SwitchResult> switchTeacher(
            @PathVariable String orderNo,
            @RequestBody SwitchTeacherCommand command) {
        return ApiResult.ok(switchTeacherService.switchTeacher(
                orderNo, command.reasonCode(), currentAccountId()));
    }

    /**
     * 取得微信支付入托管参数（002 移动端 T041，R1 闸门）。
     *
     * <p>仅 CREATED 订单可发起；支付参数由托管方代收下单返回，资金不过平台账户，
     * 支付结果只由托管方回调推进（本端点不改订单状态）。
     * 闸门关闭时由 settlement 端口返回 503，与契约一致。</p>
     */
    @PostMapping("/{orderNo}/wechat-pay-params")
    public ApiResult<SettlementPort.WechatPayParams> wechatPayParams(
            @PathVariable String orderNo,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        long accountId = currentAccountId();
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少 Idempotency-Key 请求头");
        }
        OrderView order = orderService.getOrder(orderNo, accountId);
        if (!OrderStates.CREATED.name().equals(order.status())) {
            throw new BusinessException(ErrorCode.CONFLICT, "订单状态不允许发起支付（非 CREATED）");
        }
        return ApiResult.ok(settlementPort.requestWechatPayParams(
                orderNo, order.totalAmount(), accountId, idempotencyKey));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }
}
