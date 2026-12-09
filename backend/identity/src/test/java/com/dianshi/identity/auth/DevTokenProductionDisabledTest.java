package com.dianshi.identity.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 002 移动端 T023：验证 T015「dev 登录端点生产禁用」。
 *
 * <p>两重保障，缺一不可：</p>
 * <ol>
 *   <li>生产 {@code dianshi.auth.dev-token-enabled=false} 时 {@link AuthController} 不注册（404，自动建号路径不可达）；</li>
 *   <li>生产匿名放行前缀收紧为 {@code /v1/auth/wechat/} 时，{@code /v1/auth/token} 必须携带 JWT，
 *       {@code /v1/auth/wechat/*} 仍可匿名访问。</li>
 * </ol>
 */
class DevTokenProductionDisabledTest {

    private final AuthInterceptor productionInterceptor = new AuthInterceptor(
            new JwtTokenService("dianshi-test-secret-key-at-least-32-bytes-long"),
            List.of("/v1/auth/wechat/", "/actuator/", "/error/"));

    @Test
    @DisplayName("AuthController 受 dianshi.auth.dev-token-enabled=true 条件装配，生产置 false 即不注册")
    void devTokenControllerIsConditional() {
        ConditionalOnProperty annotation =
                AnnotatedElementUtils.findMergedAnnotation(AuthController.class, ConditionalOnProperty.class);

        assertThat(annotation).isNotNull();
        assertThat(annotation.name()).containsExactly("dianshi.auth.dev-token-enabled");
        assertThat(annotation.havingValue()).isEqualTo("true");
        assertThat(annotation.matchIfMissing()).isTrue();
    }

    @Test
    @DisplayName("生产前缀下 /v1/auth/token 不再匿名可用（无 Bearer 即 401）")
    void devTokenEndpointRequiresAuthenticationInProduction() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/v1/auth/token");

        assertThatThrownBy(() -> productionInterceptor.preHandle(request, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).errorCode())
                        .isEqualTo(ErrorCode.UNAUTHORIZED));
    }

    @Test
    @DisplayName("生产前缀下微信登录/绑定仍匿名可达")
    void wechatAuthEndpointsRemainPublicInProduction() {
        for (String path : List.of("/v1/auth/wechat/login", "/v1/auth/wechat/bind")) {
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.setRequestURI(path);

            assertThat(productionInterceptor.preHandle(request, new MockHttpServletResponse(), new Object()))
                    .as(path + " 必须匿名可达")
                    .isTrue();
        }
    }

    @Test
    @DisplayName("开发默认前缀（未配置时）仍放行整段 /v1/auth/，保持本地联调可用")
    void developmentDefaultsKeepDevTokenPublic() {
        AuthInterceptor devInterceptor = new AuthInterceptor(
                new JwtTokenService("dianshi-test-secret-key-at-least-32-bytes-long"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRequestURI("/v1/auth/token");

        assertThat(devInterceptor.preHandle(request, new MockHttpServletResponse(), new Object())).isTrue();
    }
}
