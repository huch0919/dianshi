package com.dianshi.identity.auth;

import java.util.List;
import java.util.Map;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * JWT 鉴权拦截器：解析 Bearer token、写入 AuthContext，
 * 并按路径前缀做角色校验（/v1/teacher/** → TEACHER，/v1/parent/**、/v1/demands/**、
 * /v1/matches/** → GUARDIAN，/v1/ops/** → OPS）。
 */
public class AuthInterceptor implements HandlerInterceptor {

    public static final String AUTH_PRINCIPAL_ATTRIBUTE = "authPrincipal";

    private static final Map<String, Role> ROLE_PATH_PREFIXES = Map.of(
            "/v1/teacher/", Role.TEACHER,
            "/v1/parent/", Role.GUARDIAN,
            "/v1/demands/", Role.GUARDIAN,
            "/v1/matches/", Role.GUARDIAN,
            "/v1/ops/", Role.OPS);
    private static final List<String> PUBLIC_PREFIXES = List.of("/v1/auth/", "/actuator/", "/error/");

    private final JwtTokenService jwtTokenService;

    public AuthInterceptor(JwtTokenService jwtTokenService) {
        this.jwtTokenService = jwtTokenService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = request.getRequestURI();
        if (isPublicPath(path)) {
            return true;
        }
        AuthPrincipal principal = jwtTokenService.parse(extractBearerToken(request));
        Role required = requiredRole(path);
        if (required != null && principal.role() != required) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "当前角色无权访问该接口");
        }
        AuditContext.set(principal.accountId(), principal.role().name());
        request.setAttribute(AUTH_PRINCIPAL_ATTRIBUTE, principal);
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                Exception ex) {
        AuditContext.clear();
    }

    private boolean isPublicPath(String path) {
        if (path == null) {
            return false;
        }
        return path.equals("/v1/auth") || path.startsWith("/v1/auth/")
                || path.equals("/actuator") || path.startsWith("/actuator/")
                || path.equals("/error") || path.startsWith("/error/");
    }

    private String extractBearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "缺少 Authorization 凭证");
        }
        String token = header.substring("Bearer ".length()).trim();
        if (token.isEmpty()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "Authorization 凭证为空");
        }
        return token;
    }

    private Role requiredRole(String path) {
        for (Map.Entry<String, Role> entry : ROLE_PATH_PREFIXES.entrySet()) {
            String prefix = entry.getKey();
            String base = prefix.substring(0, prefix.length() - 1);
            if (path.equals(base) || path.startsWith(prefix)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
