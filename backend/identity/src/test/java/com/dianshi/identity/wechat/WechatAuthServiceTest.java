package com.dianshi.identity.wechat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.DetailBusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.identity.auth.Account;
import com.dianshi.identity.auth.AccountPhoneRepository;
import com.dianshi.identity.auth.AccountRepository;
import com.dianshi.identity.auth.JwtTokenService;
import com.dianshi.identity.auth.Role;
import com.dianshi.identity.pii.PiiPersonRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 002 移动端 T022：微信登录/绑定用例（假 {@link WechatApiClient}，仓储全部 mock）。
 *
 * <p>覆盖 FR-101/FR-102/FR-121 的关键分支：已绑定直登、未绑定引导、自动开通家长、
 * 教师命中不自动开通、openid 冲突、二次放号禁止静默迁移。</p>
 */
@ExtendWith(MockitoExtension.class)
class WechatAuthServiceTest {

    private static final String OPENID = "openid-001";
    private static final String PHONE = "13800138000";

    @Mock
    private WechatApiClient apiClient;

    @Mock
    private ObjectProvider<WechatApiClient> apiClientProvider;

    @Mock
    private WechatBindingRepository bindingRepository;

    @Mock
    private AccountRepository accountRepository;

    @Mock
    private AccountPhoneRepository accountPhoneRepository;

    @Mock
    private PiiPersonRepository piiPersonRepository;

    @Mock
    private AuditLogWriter auditLogWriter;

    private WechatProperties properties;
    private PhoneHasher phoneHasher;
    private WechatAuthService service;

    @BeforeEach
    void setUp() {
        properties = new WechatProperties();
        properties.setAppId("wx-test-app");
        properties.setAppSecret("wx-test-secret");
        phoneHasher = new PhoneHasher(properties);
        JwtTokenService jwtTokenService = new JwtTokenService("dianshi-test-secret-key-at-least-32-bytes-long");
        WechatBindingGuard guard = new WechatBindingGuard(bindingRepository, auditLogWriter, new ObjectMapper());
        service = new WechatAuthService(apiClientProvider, properties, bindingRepository, guard,
                accountRepository, accountPhoneRepository, piiPersonRepository, phoneHasher, jwtTokenService);

        lenient().when(apiClientProvider.getIfAvailable()).thenReturn(apiClient);
        lenient().when(apiClient.code2Session("code-1"))
                .thenReturn(new WechatApiClient.WxSession(OPENID, "session-key", "union-001"));
        lenient().when(apiClient.getPhoneNumber("phone-code-1")).thenReturn(PHONE);
    }

    @Test
    @DisplayName("已绑定 openid：直接签发 JWT 并带回角色与绑定号")
    void loginWithActiveBindingIssuesToken() {
        when(bindingRepository.findActiveByOpenid(OPENID)).thenReturn(Optional.of(activeBinding("WB001", 9L, "GUARDIAN")));
        when(accountRepository.findByAccountId(9L)).thenReturn(Optional.of(account(9L, Role.GUARDIAN)));

        WechatAuthService.WechatLoginResult result = service.login("code-1");

        assertThat(result.bound()).isTrue();
        assertThat(result.token()).isNotBlank();
        assertThat(result.role()).isEqualTo("GUARDIAN");
        assertThat(result.bindingNo()).isEqualTo("WB001");
        assertThat(result.accountNo()).isEqualTo("AC9");
    }

    @Test
    @DisplayName("未绑定 openid：返回 bound=false，不签发 token")
    void loginWithoutBindingNeedsBind() {
        when(bindingRepository.findActiveByOpenid(OPENID)).thenReturn(Optional.empty());

        WechatAuthService.WechatLoginResult result = service.login("code-1");

        assertThat(result.bound()).isFalse();
        assertThat(result.token()).isNull();
    }

    @Test
    @DisplayName("FR-121：无任何账号 → 自动开通 GUARDIAN 并绑定，newAccount=true")
    void bindCreatesGuardianWhenNoAccount() {
        when(bindingRepository.findActiveByOpenid(OPENID)).thenReturn(Optional.empty());
        when(bindingRepository.findActiveByPhoneHash(anyString())).thenReturn(List.of());
        when(accountPhoneRepository.findByPhoneHash(anyString())).thenReturn(Optional.empty());
        when(accountRepository.findByUsername(anyString())).thenReturn(Optional.empty());
        when(accountRepository.insert(any(Account.class))).thenReturn(42L);
        when(bindingRepository.insert(any(WechatBindingRecord.class))).thenReturn(7L);
        when(accountPhoneRepository.upsert(any(AccountPhoneRepository.AccountPhoneRecord.class))).thenReturn(true);

        WechatAuthService.WechatLoginResult result = service.bind("code-1", "phone-code-1");

        assertThat(result.bound()).isTrue();
        assertThat(result.newAccount()).isTrue();
        assertThat(result.role()).isEqualTo("GUARDIAN");
        assertThat(result.token()).isNotBlank();
    }

    @Test
    @DisplayName("FR-121：手机号命中教师账号 → 409 PHONE_IS_TEACHER，不自动开通")
    void bindTeacherPhoneIsRejected() {
        String hash = phoneHasher.hash(PHONE);
        when(bindingRepository.findActiveByOpenid(OPENID)).thenReturn(Optional.empty());
        when(bindingRepository.findActiveByPhoneHash(hash)).thenReturn(List.of());
        when(accountPhoneRepository.findByPhoneHash(hash)).thenReturn(Optional.of(
                new AccountPhoneRepository.AccountPhoneRecord(55L, hash, "PP-teacher", "MANUAL")));
        when(accountRepository.findByAccountId(55L)).thenReturn(Optional.of(account(55L, Role.TEACHER)));

        assertThatThrownBy(() -> service.bind("code-1", "phone-code-1"))
                .isInstanceOf(DetailBusinessException.class)
                .satisfies(ex -> {
                    DetailBusinessException detail = (DetailBusinessException) ex;
                    assertThat(detail.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(detail.details()).containsEntry("reason", "PHONE_IS_TEACHER");
                });
    }

    @Test
    @DisplayName("openid 已绑定其它手机号 → 409 OPENID_ALREADY_BOUND（禁止静默迁移）")
    void bindOpenidAlreadyBoundConflicts() {
        when(bindingRepository.findActiveByOpenid(OPENID))
                .thenReturn(Optional.of(activeBinding("WB002", 9L, "GUARDIAN", "another-hash")));

        assertThatThrownBy(() -> service.bind("code-1", "phone-code-1"))
                .isInstanceOf(DetailBusinessException.class)
                .satisfies(ex -> assertThat(((DetailBusinessException) ex).details())
                        .containsEntry("reason", "OPENID_ALREADY_BOUND"));
    }

    @Test
    @DisplayName("二次放号：该手机号已被其它微信账号绑定 → 409 PHONE_SECONDARY_ISSUE")
    void bindSecondaryPhoneIssuesConflict() {
        String hash = phoneHasher.hash(PHONE);
        when(bindingRepository.findActiveByOpenid(OPENID)).thenReturn(Optional.empty());
        when(bindingRepository.findActiveByPhoneHash(hash))
                .thenReturn(List.of(activeBinding("WB003", 88L, "GUARDIAN", hash)));

        assertThatThrownBy(() -> service.bind("code-1", "phone-code-1"))
                .isInstanceOf(DetailBusinessException.class)
                .satisfies(ex -> assertThat(((DetailBusinessException) ex).details())
                        .containsEntry("reason", "PHONE_SECONDARY_ISSUE"));
    }

    @Test
    @DisplayName("微信渠道未配置：抛 400 且不落任何数据")
    void bindWithoutWechatConfigurationIsRejected() {
        WechatProperties unconfigured = new WechatProperties();
        PhoneHasher hasher = new PhoneHasher(unconfigured);
        JwtTokenService jwtTokenService = new JwtTokenService("dianshi-test-secret-key-at-least-32-bytes-long");
        WechatBindingGuard guard = new WechatBindingGuard(bindingRepository, auditLogWriter, new ObjectMapper());
        WechatAuthService disabled = new WechatAuthService(apiClientProvider, unconfigured, bindingRepository, guard,
                accountRepository, accountPhoneRepository, piiPersonRepository, hasher, jwtTokenService);

        assertThatThrownBy(() -> disabled.bind("code-1", "phone-code-1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("微信渠道未启用");
    }

    private static Account account(long id, Role role) {
        return new Account(id, "AC" + id, "wx_user_" + id, null, role, "ACTIVE", Instant.now(), Instant.now(), 0);
    }

    private static WechatBindingRecord activeBinding(String bindingNo, long accountId, String role) {
        return activeBinding(bindingNo, accountId, role, "hash-current");
    }

    private static WechatBindingRecord activeBinding(String bindingNo, long accountId, String role, String phoneHash) {
        return new WechatBindingRecord(1L, bindingNo, OPENID, "union-001", accountId, role,
                "PP-current", phoneHash, WechatBindingRecord.STATUS_ACTIVE,
                Instant.now(), null, Instant.now(), Instant.now(), 0);
    }
}
