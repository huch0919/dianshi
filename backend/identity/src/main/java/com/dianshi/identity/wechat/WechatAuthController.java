package com.dianshi.identity.wechat;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.identity.auth.Role;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 微信登录/绑定端点（002 移动端 T021）。
 *
 * <p>路径划分是安全前提：</p>
 * <ul>
 *   <li>{@code /v1/auth/wechat/login|bind} 位于匿名放行前缀 {@code /v1/auth/}，登录前必须可达；</li>
 *   <li>{@code /v1/account/wechat-binding} 需登录但不限定角色——MUST NOT 放在 {@code /v1/auth/} 下，
 *       该前缀被 {@code AuthInterceptor.isPublicPath} 直接放行、不解析 JWT，拿不到当前账号。</li>
 * </ul>
 */
@RestController
public class WechatAuthController {

    private final WechatAuthService wechatAuthService;

    public WechatAuthController(WechatAuthService wechatAuthService) {
        this.wechatAuthService = wechatAuthService;
    }

    /** 请求体：登录 code / 绑定 code + 手机号动态令牌。 */
    public record LoginRequest(String code) {
    }

    public record BindRequest(String code, String phoneCode) {
    }

    @PostMapping("/v1/auth/wechat/login")
    public ApiResult<WechatAuthService.WechatLoginResult> login(@RequestBody LoginRequest request) {
        return ApiResult.ok(wechatAuthService.login(request == null ? null : request.code()));
    }

    @PostMapping("/v1/auth/wechat/bind")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResult<WechatAuthService.WechatLoginResult> bind(@RequestBody BindRequest request) {
        if (request == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请求体不能为空");
        }
        return ApiResult.ok(wechatAuthService.bind(request.code(), request.phoneCode()));
    }

    @GetMapping("/v1/account/wechat-binding")
    public ApiResult<WechatAuthService.WechatBindingView> getBinding() {
        return ApiResult.ok(wechatAuthService.getBinding(currentAccountId()));
    }

    @DeleteMapping("/v1/account/wechat-binding")
    public ApiResult<WechatAuthService.WechatUnbindResult> unbind() {
        return ApiResult.ok(wechatAuthService.unbind(currentAccountId(), currentRole()));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }

    private Role currentRole() {
        try {
            return Role.valueOf(AuditContext.actorRole());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "登录凭证角色异常");
        }
    }
}
