package com.dianshi.identity.auth;

import java.time.Duration;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthInterceptorTest {

    private static final String SECRET = "test-secret-0123456789abcdef-0123456789abcdef";

    private final JwtTokenService jwtTokenService = new JwtTokenService(SECRET);
    private final AuthInterceptor interceptor = new AuthInterceptor(jwtTokenService);

    @AfterEach
    void clearAuditContext() {
        AuditContext.clear();
    }

    @Test
    void missingTokenRejectedAsUnauthorized() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/teacher/orders");

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(), new Object()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
    }

    @Test
    void guardianForbiddenOnTeacherPath() {
        String token = token(Role.GUARDIAN, 1L, "AC1");

        MockHttpServletRequest request = request("/v1/teacher/orders", token);

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(), new Object()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void teacherAllowedOnTeacherPathAndAuditContextSet() {
        String token = token(Role.TEACHER, 2L, "AC2");

        MockHttpServletRequest request = request("/v1/teacher/orders", token);

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(AuditContext.actorAccountId()).isEqualTo(2L);
        assertThat(AuditContext.actorRole()).isEqualTo("TEACHER");
        assertThat(request.getAttribute(AuthInterceptor.AUTH_PRINCIPAL_ATTRIBUTE))
                .isEqualTo(new AuthPrincipal(2L, "AC2", Role.TEACHER));
    }

    @Test
    void guardianAllowedOnParentPath() {
        String token = token(Role.GUARDIAN, 3L, "AC3");

        MockHttpServletRequest request = request("/v1/parent/orders/O1001", token);

        assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
        assertThat(AuditContext.actorRole()).isEqualTo("GUARDIAN");
    }

    @Test
    void opsForbiddenOnParentPath() {
        String token = token(Role.OPS, 4L, "AC4");

        MockHttpServletRequest request = request("/v1/parent/orders/O1001", token);

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(), new Object()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void authAndActuatorPathsSkippedWithoutToken() {
        for (String path : new String[]{"/v1/auth/token", "/actuator/health", "/error"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);

            assertThat(interceptor.preHandle(request, new MockHttpServletResponse(), new Object()))
                    .as("路径 %s 应放行", path)
                    .isTrue();
            assertThat(AuditContext.actorAccountId()).as("路径 %s 不应写入审计上下文", path).isNull();
        }
    }

    @Test
    void malformedAuthorizationHeaderRejectedAsUnauthorized() {
        MockHttpServletRequest request = request("/v1/parent/orders/O1", "Basic dXNlcjpwYXNz");

        assertThatThrownBy(() -> interceptor.preHandle(request, new MockHttpServletResponse(), new Object()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
    }

    @Test
    void afterCompletionClearsAuditContext() {
        String token = token(Role.TEACHER, 2L, "AC2");
        MockHttpServletRequest request = request("/v1/teacher/orders", token);
        interceptor.preHandle(request, new MockHttpServletResponse(), new Object());
        assertThat(AuditContext.actorAccountId()).isEqualTo(2L);

        interceptor.afterCompletion(request, new MockHttpServletResponse(), new Object(), null);

        assertThat(AuditContext.actorAccountId()).isNull();
        assertThat(AuditContext.actorRole()).isEqualTo("SYSTEM");
    }

    private String token(Role role, long accountId, String accountNo) {
        return jwtTokenService.issue(new AuthPrincipal(accountId, accountNo, role), Duration.ofMinutes(5));
    }

    private MockHttpServletRequest request(String uri, String token) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", uri);
        request.addHeader("Authorization", "Bearer " + token);
        return request;
    }
}
