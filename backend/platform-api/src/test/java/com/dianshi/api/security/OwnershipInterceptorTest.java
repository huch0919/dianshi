package com.dianshi.api.security;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.identity.auth.AuthInterceptor;
import com.dianshi.identity.auth.AuthPrincipal;
import com.dianshi.identity.auth.Role;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OwnershipInterceptorTest {

    private final List<String> checkerCalls = new ArrayList<>();

    private OwnershipInterceptor interceptor(OwnershipChecker... checkers) {
        return new OwnershipInterceptor(List.of(checkers));
    }

    private OwnershipChecker orderChecker(boolean owns) {
        return new OwnershipChecker() {
            @Override
            public boolean supports(String resourceType) {
                return "order".equals(resourceType);
            }

            @Override
            public boolean owns(String resourceType, String resourceNo, Long accountId) {
                checkerCalls.add(resourceType + ":" + resourceNo + ":" + accountId);
                return owns;
            }
        };
    }

    private MockHttpServletRequest request(String method, Map<String, String> pathVariables, AuthPrincipal principal) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, "/v1/parent/orders/O1001");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, pathVariables);
        request.setAttribute(AuthInterceptor.AUTH_PRINCIPAL_ATTRIBUTE, principal);
        return request;
    }

    @Test
    void guardianNotOwnerForbidden() {
        OwnershipInterceptor interceptor = interceptor(orderChecker(false));
        MockHttpServletRequest request = request("GET", Map.of("orderNo", "O1001"),
                new AuthPrincipal(9L, "AC9", Role.GUARDIAN));

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(), new Object()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(checkerCalls).containsExactly("order:O1001:9");
    }

    @Test
    void guardianOwnerPasses() {
        OwnershipInterceptor interceptor = interceptor(orderChecker(true));
        MockHttpServletRequest request = request("DELETE", Map.of("orderNo", "O1001"),
                new AuthPrincipal(9L, "AC9", Role.GUARDIAN));

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(checkerCalls).containsExactly("order:O1001:9");
    }

    @Test
    void guardianOwnershipFalseOnPutForbidden() {
        OwnershipInterceptor interceptor = interceptor(orderChecker(false));
        MockHttpServletRequest request = request("PUT", Map.of("orderNo", "O1001"),
                new AuthPrincipal(9L, "AC9", Role.GUARDIAN));

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(), new Object()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void opsRoleDoesNotTriggerOwnershipCheck() {
        OwnershipInterceptor interceptor = interceptor(orderChecker(false));
        MockHttpServletRequest request = request("GET", Map.of("orderNo", "O1001"),
                new AuthPrincipal(1L, "AC1", Role.OPS));

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(checkerCalls).isEmpty();
    }

    @Test
    void noRegisteredCheckerPasses() {
        OwnershipInterceptor interceptor = interceptor();
        MockHttpServletRequest request = request("GET", Map.of("orderNo", "O1001"),
                new AuthPrincipal(9L, "AC9", Role.GUARDIAN));

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
    }

    @Test
    void unsupportedResourceTypePasses() {
        OwnershipInterceptor interceptor = interceptor(orderChecker(false));
        MockHttpServletRequest request = request("GET", Map.of("studentNo", "S2001"),
                new AuthPrincipal(9L, "AC9", Role.GUARDIAN));

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(checkerCalls).isEmpty();
    }

    @Test
    void otherMethodsSkipped() {
        OwnershipInterceptor interceptor = interceptor(orderChecker(false));
        MockHttpServletRequest request = request("POST", Map.of("orderNo", "O1001"),
                new AuthPrincipal(9L, "AC9", Role.GUARDIAN));

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(checkerCalls).isEmpty();
    }

    @Test
    void missingPrincipalPasses() {
        OwnershipInterceptor interceptor = interceptor(orderChecker(false));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/parent/orders/O1001");
        request.setAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE, Map.of("orderNo", "O1001"));

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
    }
}
