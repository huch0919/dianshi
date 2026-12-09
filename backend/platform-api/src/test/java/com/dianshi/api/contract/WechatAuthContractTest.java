package com.dianshi.api.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.error.GlobalExceptionHandler;
import com.dianshi.identity.auth.Role;
import com.dianshi.identity.wechat.WechatAuthController;
import com.dianshi.identity.wechat.WechatAuthService;
import com.dianshi.identity.wechat.WechatAuthService.WechatBindingView;
import com.dianshi.identity.wechat.WechatAuthService.WechatLoginResult;
import com.dianshi.identity.wechat.WechatAuthService.WechatUnbindResult;
import com.dianshi.identity.wechat.WechatBindingGuard;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 002 移动端 T044：微信登录/绑定/解绑契约测试（纳入既有契约测试集合）。
 *
 * <p>两类断言：</p>
 * <ol>
 *   <li>契约文档锁定：四个端点的路径/方法存在，bind 要求 code+phoneCode，
 *       BindConflict.reason 恰为三种冲突原因；</li>
 *   <li>控制器行为：201/200/404 状态码与 {@code {code,message,reason}} 错误体，
 *       与 contracts/mobile-api.yaml 一致。</li>
 * </ol>
 */
class WechatAuthContractTest {

    private static final String CONTRACT_DIR = "specs/002-mobile-app-spec/contracts";
    private static final String MOBILE_API = "mobile-api.yaml";

    private final ObjectMapper yaml = new ObjectMapper(new YAMLFactory());

    private WechatAuthService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = mock(WechatAuthService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new WechatAuthController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        AuditContext.set(1L, "GUARDIAN");
    }

    @AfterEach
    void tearDown() {
        AuditContext.clear();
    }

    @Test
    @DisplayName("契约锁定：登录/绑定匿名端点与绑定管理端点分属不同前缀")
    void contractLocksEndpointPaths() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> paths = asMap(document.get("paths"));

        assertThat(paths).containsKeys("/v1/auth/wechat/login", "/v1/auth/wechat/bind",
                "/v1/account/wechat-binding");
        assertThat(asMap(paths.get("/v1/account/wechat-binding"))).containsKeys("get", "delete");

        Map<String, Object> login = asMap(asMap(paths.get("/v1/auth/wechat/login")).get("post"));
        assertThat(asList(login.get("security"))).as("微信登录必须显式声明 security: []（登录前匿名可达）").isEmpty();

        Map<String, Object> bind = asMap(asMap(paths.get("/v1/auth/wechat/bind")).get("post"));
        Map<String, Object> bindSchema = asMap(asMap(asMap(asMap(bind.get("requestBody")).get("content"))
                .get("application/json")).get("schema"));
        assertThat(asList(bindSchema.get("required")))
                .as("bind 请求必须要求 code + phoneCode")
                .containsExactly("code", "phoneCode");
        assertThat(parameterRefs(bind))
                .as("bind 必须声明幂等键参数（FR-121 不重复开通）")
                .contains("#/components/parameters/IdempotencyKey");
    }

    @Test
    @DisplayName("契约锁定：BindConflict.reason 恰为三种冲突原因，WechatLoginResult 含 bound/newAccount")
    void contractLocksConflictReasonsAndLoginResult() throws IOException {
        Map<String, Object> document = document();
        Map<String, Object> conflict = asMap(asMap(asMap(asMap(document.get("components")).get("schemas"))
                .get("BindConflict")));
        Map<String, Object> reason = asMap(asMap(asList(conflict.get("allOf")).get(1)).get("properties"));
        assertThat(asList(asMap(reason.get("reason")).get("enum")))
                .as("BindConflict.reason 枚举必须恰为三种")
                .containsExactly("OPENID_ALREADY_BOUND", "PHONE_IS_TEACHER", "PHONE_SECONDARY_ISSUE");

        Map<String, Object> loginResult = asMap(asMap(asMap(document.get("components")).get("schemas"))
                .get("WechatLoginResult"));
        assertThat(asMap(loginResult.get("properties"))).containsKeys("bound", "token", "accountId",
                "accountNo", "role", "newAccount", "bindingNo");
    }

    @Test
    @DisplayName("bind 成功返回 201 与 bound=true 的登录态")
    void bindReturnsCreatedWithToken() throws Exception {
        when(service.bind(anyString(), anyString())).thenReturn(
                new WechatLoginResult(true, "jwt-token", 42L, "AC42", "GUARDIAN", true, "WB001"));

        mockMvc.perform(post("/v1/auth/wechat/bind")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-1")
                        .content("{\"code\":\"c1\",\"phoneCode\":\"pc1\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.bound").value(true))
                .andExpect(jsonPath("$.data.token").value("jwt-token"))
                .andExpect(jsonPath("$.data.newAccount").value(true));
    }

    @Test
    @DisplayName("绑定冲突返回 409 且平铺 reason=PHONE_IS_TEACHER（客户端据此引导入驻）")
    void bindConflictReturnsReason() throws Exception {
        when(service.bind(anyString(), anyString()))
                .thenThrow(WechatBindingGuard.conflict("PHONE_IS_TEACHER", "该手机号已是教师账号"));

        mockMvc.perform(post("/v1/auth/wechat/bind")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-2")
                        .content("{\"code\":\"c1\",\"phoneCode\":\"pc1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(ErrorCode.CONFLICT.code()))
                .andExpect(jsonPath("$.reason").value("PHONE_IS_TEACHER"));
    }

    @Test
    @DisplayName("二次放号返回 409 reason=PHONE_SECONDARY_ISSUE（禁止静默迁移）")
    void secondaryPhoneConflictReturnsReason() throws Exception {
        when(service.bind(anyString(), anyString()))
                .thenThrow(WechatBindingGuard.conflict("PHONE_SECONDARY_ISSUE", "该手机号已绑定其它微信账号"));

        mockMvc.perform(post("/v1/auth/wechat/bind")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", "idem-3")
                        .content("{\"code\":\"c1\",\"phoneCode\":\"pc1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.reason").value("PHONE_SECONDARY_ISSUE"));
    }

    @Test
    @DisplayName("查询绑定：有绑定返回脱敏视图，无绑定返回 404 + 业务码")
    void getBindingReturnsViewOrNotFound() throws Exception {
        when(service.getBinding(1L)).thenReturn(
                new WechatBindingView("WB001", "GUARDIAN", "138****8000", Instant.parse("2026-12-09T00:00:00Z"), "ACTIVE"));

        mockMvc.perform(get("/v1/account/wechat-binding"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bindingNo").value("WB001"))
                .andExpect(jsonPath("$.data.maskedPhone").value("138****8000"));

        when(service.getBinding(1L)).thenThrow(new BusinessException(ErrorCode.NOT_FOUND, "当前账号无微信绑定"));

        mockMvc.perform(get("/v1/account/wechat-binding"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(ErrorCode.NOT_FOUND.code()));
    }

    @Test
    @DisplayName("解绑返回 200 与 UNBOUND 状态")
    void unbindReturnsUnboundStatus() throws Exception {
        when(service.unbind(eq(1L), any(Role.class))).thenReturn(
                new WechatUnbindResult("WB001", "UNBOUND", Instant.parse("2026-12-09T01:00:00Z")));

        mockMvc.perform(delete("/v1/account/wechat-binding").header("Idempotency-Key", "idem-4"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UNBOUND"));
    }

    private Map<String, Object> document() throws IOException {
        return yaml.readValue(Files.readString(contractFile()), new TypeReference<>() {
        });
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

    private List<String> parameterRefs(Map<String, Object> detail) {
        List<String> refs = new ArrayList<>();
        if (detail.get("parameters") instanceof List<?> list) {
            for (Object item : list) {
                Object ref = asMap(item).get("$ref");
                if (ref != null) {
                    refs.add(String.valueOf(ref));
                }
            }
        }
        return refs;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private List<Object> asList(Object value) {
        return value instanceof List<?> list ? (List<Object>) list : List.of();
    }
}
