package com.dianshi.ops.notify;

import java.time.Instant;
import java.util.List;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 订阅消息端点（002 移动端 T055，FR-114/FR-115）。
 *
 * <p>模板 ID 由服务端按 {@code eventType} 解析，客户端 MUST NOT 传模板 ID；
 * 路径 {@code /v1/notify/**} 不在角色前缀表内 = 需登录但不限定角色（家长/教师本人）。</p>
 */
@RestController
public class NotifyController {

    private final SubscribeMessageService subscribeMessageService;

    public NotifyController(SubscribeMessageService subscribeMessageService) {
        this.subscribeMessageService = subscribeMessageService;
    }

    /** 登记一次性订阅票据（201）。 */
    @PostMapping("/v1/notify/subscriptions")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<SubscribeGrantView> register(@RequestBody SubscribeGrantCreate command) {
        if (command == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        }
        SubscribeGrantRecord record = subscribeMessageService.register(
                currentAccountId(), command.eventType(), command.bizRef());
        return ApiResult.ok(view(record));
    }

    /** 查询本人订阅票据与发送记录。 */
    @GetMapping("/v1/notify/subscriptions")
    public ApiResult<SubscribeGrantList> list(@RequestParam(required = false) String eventType) {
        List<SubscribeGrantView> items = subscribeMessageService.list(currentAccountId(), eventType)
                .stream().map(NotifyController::view).toList();
        return ApiResult.ok(new SubscribeGrantList(items));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }

    private static SubscribeGrantView view(SubscribeGrantRecord record) {
        return new SubscribeGrantView(record.grantNo(), record.eventType(), record.status(),
                record.bizRef(), record.sentAt(), record.createdAt());
    }

    /** 登记请求体（契约 SubscribeGrantCreate）。 */
    public record SubscribeGrantCreate(String eventType, String bizRef) {
    }

    /** 票据视图（契约 SubscribeGrantView）。 */
    public record SubscribeGrantView(String grantNo, String eventType, String status,
                                     String bizRef, Instant sentAt, Instant createdAt) {
    }

    /** 列表响应。 */
    public record SubscribeGrantList(List<SubscribeGrantView> items) {
    }
}
