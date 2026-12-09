package com.dianshi.api.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import com.dianshi.common.error.GlobalExceptionHandler;
import com.dianshi.identity.auth.AuthInterceptor;
import com.dianshi.identity.auth.AuthPrincipal;
import com.dianshi.identity.auth.JwtTokenService;
import com.dianshi.identity.auth.Role;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 002 移动端 T075：渠道一致性回归（FR-104 / SC-102）。
 *
 * <p>断言「同一账号在 Web 与移动端可见、可操作范围完全一致」：</p>
 * <ol>
 *   <li>契约层：mobile-api.yaml 的全部路径要么是微信匿名登录前缀，要么落在与 Web 相同的
 *       角色前缀（{@code /v1/parent|teacher/}）或登录即达的共享前缀（{@code /v1/account|notify/}），
 *       不得出现 {@code /v1/ops/} 与 {@code /internal/}；</li>
 *   <li>鉴权层：{@link AuthInterceptor} 只依据 JWT 角色判定可达范围，附加移动端渠道头
 *       不改变结果；同一 JWT 在 Web 与移动端调用同一路径的判定完全相同。</li>
 * </ol>
 */
class ChannelConsistencyContractTest {

    private static final String CONTRACT_DIR = "specs/002-mobile-app-spec/contracts";
    private static final String MOBILE_API = "mobile-api.yaml";
    /** 生产收紧后的匿名前缀：只有微信登录/绑定匿名可达。 */
    private static final List<String> PUBLIC_PREFIXES = List.of("/v1/auth/wechat/", "/actuator/", "/error/");
    private static final String MOBILE_CHANNEL_HEADER = "X-Client-Channel";

    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());
    private final JwtTokenService jwt = new JwtTokenService(
            "dianshi-test-jwt-secret-key-at-least-32-bytes-long");

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ParentProbe(), new TeacherProbe(), new AccountProbe(),
                        new NotifyProbe(), new OpsProbe(), new WechatLoginProbe())
                .addInterceptors(new AuthInterceptor(jwt, PUBLIC_PREFIXES))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    @DisplayName("契约锁定：移动端路径不越过角色前缀，且不含运营/内部端点")
    void mobilePathsStayWithinAccountRoleScope() throws IOException {
        Map<String, Object> document = yaml.readValue(Files.readString(contractFile()),
                new TypeReference<>() {
                });
        @SuppressWarnings("unchecked")
        Map<String, Object> paths = document.get("paths") instanceof Map<?, ?> map
                ? (Map<String, Object>) map : Map.of();

        assertThat(paths).isNotEmpty();
        for (String path : paths.keySet()) {
            assertThat(path)
                    .as("移动端契约不得暴露运营或内部端点")
                    .doesNotStartWith("/v1/ops/")
                    .doesNotStartWith("/internal/");
            boolean anonymousLogin = path.startsWith("/v1/auth/wechat/");
            boolean roleScoped = path.startsWith("/v1/parent/") || path.startsWith("/v1/teacher/");
            // 登录即达、不限定角色的既有前缀：账号绑定、订阅票据、订单（含 R1 闸门下的支付参数）
            boolean loginRequired = path.startsWith("/v1/account/") || path.startsWith("/v1/notify/")
                    || path.startsWith("/v1/orders/");
            assertThat(anonymousLogin || roleScoped || loginRequired)
                    .as("路径 %s 必须落在与 Web 一致的角色范围或登录即达范围", path)
                    .isTrue();
        }
    }

    @Test
    @DisplayName("同一账号：家长 JWT 跨渠道可达范围一致，越权路径恒为 403")
    void guardianTokenSeesSameScopeOnBothChannels() throws Exception {
        String token = jwt.issue(new AuthPrincipal(42L, "AC42", Role.GUARDIAN), Duration.ofHours(24));

        expectOk(get("/v1/parent/probe"), token, null);
        expectOk(get("/v1/account/probe"), token, null);
        expectOk(get("/v1/notify/probe"), token, null);
        expectForbidden(get("/v1/teacher/probe"), token, null);
        expectForbidden(get("/v1/ops/probe"), token, null);

        expectOk(get("/v1/parent/probe"), token, "miniprogram");
        expectForbidden(get("/v1/teacher/probe"), token, "miniprogram");
    }

    @Test
    @DisplayName("教师与运营账号的可达范围与 Web 一致，账号角色是唯一判定依据")
    void teacherAndOpsScopesAreRoleOnly() throws Exception {
        String teacher = jwt.issue(new AuthPrincipal(7L, "AC7", Role.TEACHER), Duration.ofHours(24));
        expectOk(get("/v1/teacher/probe"), teacher, "miniprogram");
        expectForbidden(get("/v1/parent/probe"), teacher, "miniprogram");

        String ops = jwt.issue(new AuthPrincipal(9L, "AC9", Role.OPS), Duration.ofHours(24));
        expectOk(get("/v1/ops/probe"), ops, null);
        expectForbidden(get("/v1/parent/probe"), ops, null);
        expectForbidden(get("/v1/teacher/probe"), ops, null);
    }

    @Test
    @DisplayName("匿名策略：仅 /v1/auth/wechat/ 匿名可达，其余业务路径必须登录")
    void onlyWechatAuthIsAnonymous() throws Exception {
        expectOk(get("/v1/auth/wechat/login-probe"), null, "miniprogram");
        expectUnauthorized(get("/v1/parent/probe"), null, "miniprogram");
        expectUnauthorized(get("/v1/account/probe"), null, null);
        expectUnauthorized(get("/v1/notify/probe"), null, null);
    }

    private void expectOk(MockHttpServletRequestBuilder request, String token, String channel) throws Exception {
        mockMvc.perform(authenticated(request, token, channel)).andExpect(status().isOk());
    }

    private void expectForbidden(MockHttpServletRequestBuilder request, String token, String channel)
            throws Exception {
        mockMvc.perform(authenticated(request, token, channel)).andExpect(status().isForbidden());
    }

    private void expectUnauthorized(MockHttpServletRequestBuilder request, String token, String channel)
            throws Exception {
        mockMvc.perform(authenticated(request, token, channel)).andExpect(status().isUnauthorized());
    }

    private MockHttpServletRequestBuilder authenticated(MockHttpServletRequestBuilder request,
                                                        String token, String channel) {
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (channel != null) {
            request.header(MOBILE_CHANNEL_HEADER, channel);
        }
        return request;
    }

    private Path contractFile() {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve(CONTRACT_DIR).resolve(MOBILE_API);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("未找到契约文件 " + CONTRACT_DIR + "/" + MOBILE_API);
    }

    @RestController
    static class ParentProbe {
        @GetMapping("/v1/parent/probe")
        Map<String, Object> get() {
            return Map.of("ok", true);
        }
    }

    @RestController
    static class TeacherProbe {
        @GetMapping("/v1/teacher/probe")
        Map<String, Object> get() {
            return Map.of("ok", true);
        }
    }

    @RestController
    static class AccountProbe {
        @GetMapping("/v1/account/probe")
        Map<String, Object> get() {
            return Map.of("ok", true);
        }
    }

    @RestController
    static class NotifyProbe {
        @GetMapping("/v1/notify/probe")
        Map<String, Object> get() {
            return Map.of("ok", true);
        }
    }

    @RestController
    static class OpsProbe {
        @GetMapping("/v1/ops/probe")
        Map<String, Object> get() {
            return Map.of("ok", true);
        }
    }

    @RestController
    static class WechatLoginProbe {
        @GetMapping("/v1/auth/wechat/login-probe")
        Map<String, Object> get() {
            return Map.of("ok", true);
        }
    }
}
