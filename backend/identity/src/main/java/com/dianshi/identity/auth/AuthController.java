package com.dianshi.identity.auth;

import java.time.Duration;
import java.util.UUID;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * M1 dev 简化登录端点：按 username 查账号，不存在则按请求角色自动创建 dev 账号，
 * 均不校验密码，签发 24h JWT。生产化前必须替换为密码校验（BCrypt）。
 *
 * <p>002 移动端 T015：受 {@code dianshi.auth.dev-token-enabled} 控制，
 * 生产置 false 时本控制器不注册，{@code POST /v1/auth/token} 直接 404，自动建号路径不可达。</p>
 */
@RestController
@RequestMapping("/v1/auth")
@ConditionalOnProperty(name = "dianshi.auth.dev-token-enabled", havingValue = "true", matchIfMissing = true)
public class AuthController {

    private static final Duration TOKEN_TTL = Duration.ofHours(24);

    private final AccountRepository accountRepository;
    private final JwtTokenService jwtTokenService;

    public AuthController(AccountRepository accountRepository, JwtTokenService jwtTokenService) {
        this.accountRepository = accountRepository;
        this.jwtTokenService = jwtTokenService;
    }

    public record TokenRequest(String username, String password, String role) {
    }

    public record TokenResponse(String token, String accountNo, String role) {
    }

    @PostMapping("/token")
    public TokenResponse issueToken(@RequestBody TokenRequest request) {
        if (request.username() == null || request.username().isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "username 不能为空");
        }
        Account account = accountRepository.findByUsername(request.username().trim())
                .orElseGet(() -> createDevAccount(request));
        if (!"ACTIVE".equals(account.status())) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "账号已停用");
        }
        AuthPrincipal principal = new AuthPrincipal(account.id(), account.accountNo(), account.role());
        String token = jwtTokenService.issue(principal, TOKEN_TTL);
        return new TokenResponse(token, account.accountNo(), account.role().name());
    }

    private Account createDevAccount(TokenRequest request) {
        Role role = parseRole(request.role());
        String accountNo = "AC" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        Account created = new Account(null, accountNo, request.username().trim(), null, role, "ACTIVE", null, null, 0);
        long id = accountRepository.insert(created);
        return new Account(id, accountNo, created.username(), null, role, "ACTIVE", null, null, 0);
    }

    private Role parseRole(String role) {
        if (role == null || role.isBlank()) {
            return Role.GUARDIAN;
        }
        try {
            return Role.valueOf(role.trim());
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "未知角色：" + role);
        }
    }
}
