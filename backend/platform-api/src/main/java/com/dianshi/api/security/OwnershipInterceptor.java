package com.dianshi.api.security;

import java.util.List;
import java.util.Map;

import com.dianshi.identity.auth.AuthInterceptor;
import com.dianshi.identity.auth.AuthPrincipal;
import com.dianshi.identity.auth.Role;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * 资源归属校验拦截器：对带路径变量 {orderNo}/{studentNo}/{demandNo} 的 GET/PUT/DELETE 请求，
 * 校验 GUARDIAN 角色对资源的归属。TEACHER/OPS 不触发归属校验；
 * 无注册 checker 时直接放行（M1 机制先行，M3 落地实现）。
 */
public class OwnershipInterceptor implements HandlerInterceptor {

    private static final List<String> CHECKED_METHODS = List.of("GET", "PUT", "DELETE");
    private static final List<Map.Entry<String, String>> RESOURCE_PATH_VARIABLES = List.of(
            Map.entry("orderNo", "order"),
            Map.entry("studentNo", "student"),
            Map.entry("demandNo", "demand"));

    private final List<OwnershipChecker> checkers;

    public OwnershipInterceptor(List<OwnershipChecker> checkers) {
        this.checkers = List.copyOf(checkers);
    }

    @Override
    @SuppressWarnings("unchecked")
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!CHECKED_METHODS.contains(request.getMethod())) {
            return true;
        }
        Map<String, String> pathVariables =
                (Map<String, String>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (pathVariables == null) {
            return true;
        }
        for (Map.Entry<String, String> variable : RESOURCE_PATH_VARIABLES) {
            String resourceNo = pathVariables.get(variable.getKey());
            if (resourceNo == null) {
                continue;
            }
            checkOwnership(request, variable.getValue(), resourceNo);
            return true;
        }
        return true;
    }

    private void checkOwnership(HttpServletRequest request, String resourceType, String resourceNo) {
        if (!(request.getAttribute(AuthInterceptor.AUTH_PRINCIPAL_ATTRIBUTE) instanceof AuthPrincipal principal)) {
            return;
        }
        if (principal.role() != Role.GUARDIAN) {
            return;
        }
        OwnershipChecker checker = checkers.stream()
                .filter(candidate -> candidate.supports(resourceType))
                .findFirst()
                .orElse(null);
        if (checker == null) {
            return;
        }
        if (!checker.owns(resourceType, resourceNo, principal.accountId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权访问该资源");
        }
    }
}
