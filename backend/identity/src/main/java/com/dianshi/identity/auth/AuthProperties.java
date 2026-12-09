package com.dianshi.identity.auth;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 认证相关配置（002 移动端 T015）：前缀 {@code dianshi.auth.*}。
 *
 * <p>dev 简化登录端点（{@code POST /v1/auth/token}，按 username 自动建号、不校验密码）仅供开发联调，
 * 生产 MUST 将 {@code dev-token-enabled} 置 false（端点不再注册）并收紧 {@code public-prefixes} 为
 * {@code /v1/auth/wechat/}，避免匿名建号成为生产入口。</p>
 */
@Component
@ConfigurationProperties(prefix = "dianshi.auth")
public class AuthProperties {

    /** 开发默认放行前缀：整段 {@code /v1/auth/}（含 dev token 端点）。 */
    public static final List<String> DEV_PUBLIC_PREFIXES = List.of("/v1/auth/");

    /** 生产推荐放行前缀：仅微信登录/绑定可达。 */
    public static final List<String> PROD_PUBLIC_PREFIXES = List.of("/v1/auth/wechat/");

    /** dev 简化登录端点开关（默认开，便于本地联调）。 */
    private boolean devTokenEnabled = true;

    /** 匿名放行前缀（actuator/error 由拦截器固定放行，无需在此重复配置）。 */
    private List<String> publicPrefixes = DEV_PUBLIC_PREFIXES;

    public boolean isDevTokenEnabled() {
        return devTokenEnabled;
    }

    public void setDevTokenEnabled(boolean devTokenEnabled) {
        this.devTokenEnabled = devTokenEnabled;
    }

    public List<String> getPublicPrefixes() {
        return publicPrefixes;
    }

    public void setPublicPrefixes(List<String> publicPrefixes) {
        this.publicPrefixes = publicPrefixes == null || publicPrefixes.isEmpty()
                ? DEV_PUBLIC_PREFIXES
                : List.copyOf(publicPrefixes);
    }
}
