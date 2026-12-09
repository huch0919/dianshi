package com.dianshi.identity.wechat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.idempotency.Idempotent;
import com.dianshi.identity.auth.Account;
import com.dianshi.identity.auth.AccountPhoneRepository;
import com.dianshi.identity.auth.AccountRepository;
import com.dianshi.identity.auth.AuthPrincipal;
import com.dianshi.identity.auth.JwtTokenService;
import com.dianshi.identity.auth.Role;
import com.dianshi.identity.pii.PiiPersonRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 微信登录与绑定用例（002 移动端 T018/T019，FR-101/FR-102/FR-121）。
 *
 * <p>登录：openid → ACTIVE 绑定 → 复用既有 {@link JwtTokenService} 签发标准 JWT，
 * {@code AuthInterceptor} 与各角色路径前缀校验零改动。</p>
 *
 * <p>绑定（FR-121）：手机号命中既有家长账号 → 绑定；命中教师账号 → 409 引导入驻
 * （MUST NOT 自动开通教师）；无任何账号 → 自动开通 GUARDIAN 后绑定。
 * 手机号明文只入 {@code ds_pii}（经 {@link PiiPersonRepository#encryptAndStore}），
 * 域库仅存 {@code phone_ref} 与加盐 {@code phone_hash}；
 * 手机号 → 账号的反查统一走 {@code account_phone}（uk_phone_hash），
 * 因此 {@code account.username} 保持「非手机号明文的可生成编号」。</p>
 */
@Service
public class WechatAuthService {

    /** 与 dev 登录端点一致的会话时长。 */
    static final Duration TOKEN_TTL = Duration.ofHours(24);

    private static final String SOURCE_WECHAT_BIND = "WECHAT_BIND";

    private final ObjectProvider<WechatApiClient> apiClientProvider;
    private final WechatProperties properties;
    private final WechatBindingRepository bindingRepository;
    private final WechatBindingGuard bindingGuard;
    private final AccountRepository accountRepository;
    private final AccountPhoneRepository accountPhoneRepository;
    private final PiiPersonRepository piiPersonRepository;
    private final PhoneHasher phoneHasher;
    private final JwtTokenService jwtTokenService;

    public WechatAuthService(ObjectProvider<WechatApiClient> apiClientProvider,
                             WechatProperties properties,
                             WechatBindingRepository bindingRepository,
                             WechatBindingGuard bindingGuard,
                             AccountRepository accountRepository,
                             AccountPhoneRepository accountPhoneRepository,
                             PiiPersonRepository piiPersonRepository,
                             PhoneHasher phoneHasher,
                             JwtTokenService jwtTokenService) {
        this.apiClientProvider = apiClientProvider;
        this.properties = properties;
        this.bindingRepository = bindingRepository;
        this.bindingGuard = bindingGuard;
        this.accountRepository = accountRepository;
        this.accountPhoneRepository = accountPhoneRepository;
        this.piiPersonRepository = piiPersonRepository;
        this.phoneHasher = phoneHasher;
        this.jwtTokenService = jwtTokenService;
    }

    /** 微信登录：已绑定直接签发 JWT；未绑定返回 bound=false 交由客户端走授权手机号绑定。 */
    public WechatLoginResult login(String code) {
        String openid = requireClient().code2Session(requireCode(code)).openid();
        Optional<WechatBindingRecord> active = bindingRepository.findActiveByOpenid(openid);
        if (active.isEmpty()) {
            return WechatLoginResult.needBind();
        }
        WechatBindingRecord binding = active.get();
        Account account = requireUsableAccount(binding.accountId());
        return issued(account, binding.bindingNo(), false);
    }

    /**
     * 手机号授权后绑定（FR-121）。幂等键由 {@code @Idempotent} 保证：同一 Idempotency-Key
     * 重放返回首次结果，不会重复开通账号。
     */
    @Transactional
    @Idempotent(scope = Idempotent.Scope.ACCOUNT)
    public WechatLoginResult bind(String code, String phoneCode) {
        WechatApiClient client = requireClient();
        WechatApiClient.WxSession session = client.code2Session(requireCode(code));
        String phone = client.getPhoneNumber(requirePhoneCode(phoneCode));
        String phoneHash = phoneHasher.hash(phone);
        String openid = session.openid();

        // 1) openid 已绑定：手机号一致视为幂等成功；不一致须先解绑（禁止静默迁移）
        Optional<WechatBindingRecord> active = bindingRepository.findActiveByOpenid(openid);
        if (active.isPresent()) {
            WechatBindingRecord binding = active.get();
            if (phoneHash.equals(binding.phoneHash())) {
                Account bound = requireUsableAccount(binding.accountId());
                return issued(bound, binding.bindingNo(), false);
            }
            throw WechatBindingGuard.conflict("OPENID_ALREADY_BOUND", "该微信已绑定其它账号，请先解绑后重试");
        }

        // 2) 二次放号：该手机号已通过微信绑定到其它账号 → 禁止静默迁移，转人工核验
        List<WechatBindingRecord> samePhone = bindingRepository.findActiveByPhoneHash(phoneHash);
        if (!samePhone.isEmpty()) {
            throw WechatBindingGuard.conflict("PHONE_SECONDARY_ISSUE", "该手机号已绑定其它微信账号，需人工核验");
        }

        // 3) 手机号命中既有账号（account_phone 反向解析）：教师引导入驻，家长直接绑定
        Optional<AccountPhoneRepository.AccountPhoneRecord> phoneOwner =
                accountPhoneRepository.findByPhoneHash(phoneHash);
        Account account = null;
        String personRef;
        if (phoneOwner.isPresent()) {
            AccountPhoneRepository.AccountPhoneRecord owner = phoneOwner.get();
            Optional<Account> existing = accountRepository.findByAccountId(owner.accountId());
            if (existing.isPresent() && existing.get().role() == Role.TEACHER) {
                throw WechatBindingGuard.conflict("PHONE_IS_TEACHER", "该手机号已是教师账号，请前往教师端完成入驻后登录");
            }
            if (existing.isPresent() && existing.get().role() == Role.GUARDIAN) {
                account = existing.get();
            }
            // 手机号密文已存在：复用其 person_ref，避免重复落 PII
            personRef = owner.phoneRef();
        } else {
            personRef = "PP" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();
            piiPersonRepository.encryptAndStore(personRef, null, null, phone, null, false);
        }

        // 4) 无任何账号 → 自动开通 GUARDIAN（username 用 openid 派生编号，不用手机号明文）
        boolean newAccount = false;
        if (account == null) {
            account = createGuardianAccount(openid);
            newAccount = true;
        }

        // 5) 建立绑定 + 手机号映射（跨账号归属即二次放号，回滚整笔绑定）
        WechatBindingRecord binding = bindingGuard.bind(openid, session.unionid(), account, personRef, phoneHash);
        boolean phoneOwnedByAccount = accountPhoneRepository.upsert(
                new AccountPhoneRepository.AccountPhoneRecord(account.id(), phoneHash, personRef, SOURCE_WECHAT_BIND));
        if (!phoneOwnedByAccount) {
            throw WechatBindingGuard.conflict("PHONE_SECONDARY_ISSUE", "该手机号已归属其它账号，需人工核验");
        }
        return issued(account, binding.bindingNo(), newAccount);
    }

    /** 当前账号的 ACTIVE 绑定视图（脱敏手机号）；无绑定抛 404。 */
    public WechatBindingView getBinding(long accountId) {
        WechatBindingRecord binding = bindingRepository.findActiveByAccountId(accountId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "当前账号无微信绑定"));
        return new WechatBindingView(binding.bindingNo(), binding.role(), maskedPhone(binding.phoneRef()),
                binding.boundAt(), binding.status());
    }

    /** 解绑当前账号的微信绑定（保留历史），返回解绑结果；无绑定抛 404。 */
    @Idempotent(scope = Idempotent.Scope.ACCOUNT)
    public WechatUnbindResult unbind(long accountId, Role role) {
        WechatBindingRecord binding = bindingRepository.findActiveByAccountId(accountId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "当前账号无微信绑定"));
        Instant unboundAt = bindingGuard.unbind(accountId, role.name());
        return new WechatUnbindResult(binding.bindingNo(), WechatBindingRecord.STATUS_UNBOUND, unboundAt);
    }

    private Account createGuardianAccount(String openid) {
        // username 确定性派生：同一 openid 重绑复用同一登录名，不会因换号产生重复账号
        String username = "wx_" + phoneHasher.hash(openid).substring(0, 32);
        Optional<Account> existing = accountRepository.findByUsername(username);
        if (existing.isPresent()) {
            Account account = existing.get();
            if (account.role() != Role.GUARDIAN) {
                throw new BusinessException(ErrorCode.CONFLICT, "该微信关联账号角色异常，请联系客服");
            }
            return requireUsableAccount(account.id());
        }
        String accountNo = "AC" + UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase();
        Account created = new Account(null, accountNo, username, null, Role.GUARDIAN, "ACTIVE", null, null, 0);
        long id = accountRepository.insert(created);
        return new Account(id, accountNo, username, null, Role.GUARDIAN, "ACTIVE", null, null, 0);
    }

    private Account requireUsableAccount(long accountId) {
        Account account = accountRepository.findByAccountId(accountId)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED, "绑定账号不存在，请联系客服"));
        if (!"ACTIVE".equals(account.status())) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "账号已停用");
        }
        return account;
    }

    private WechatLoginResult issued(Account account, String bindingNo, boolean newAccount) {
        AuthPrincipal principal = new AuthPrincipal(account.id(), account.accountNo(), account.role());
        String token = jwtTokenService.issue(principal, TOKEN_TTL);
        return new WechatLoginResult(true, token, account.id(), account.accountNo(),
                account.role().name(), newAccount, bindingNo);
    }

    private String maskedPhone(String personRef) {
        if (personRef == null || personRef.isBlank()) {
            return null;
        }
        String phone = piiPersonRepository.loadDecrypted(personRef).phone();
        if (phone == null || phone.length() < 7) {
            return null;
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }

    private WechatApiClient requireClient() {
        WechatApiClient client = apiClientProvider.getIfAvailable();
        if (client == null || !properties.configured()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "微信渠道未启用：请联系管理员配置小程序 AppID/AppSecret");
        }
        return client;
    }

    private static String requireCode(String code) {
        if (code == null || code.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "code 不能为空");
        }
        return code.trim();
    }

    private static String requirePhoneCode(String phoneCode) {
        if (phoneCode == null || phoneCode.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "phoneCode 不能为空");
        }
        return phoneCode.trim();
    }

    /** 登录/绑定响应（契约 WechatLoginResult）。 */
    public record WechatLoginResult(boolean bound, String token, Long accountId, String accountNo,
                                    String role, boolean newAccount, String bindingNo) {

        static WechatLoginResult needBind() {
            return new WechatLoginResult(false, null, null, null, null, false, null);
        }
    }

    /** 绑定查询视图（契约 WechatBindingView）。 */
    public record WechatBindingView(String bindingNo, String role, String maskedPhone,
                                    Instant boundAt, String status) {
    }

    /** 解绑结果。 */
    public record WechatUnbindResult(String bindingNo, String status, Instant unboundAt) {
    }
}
