package com.dianshi.identity.wechat;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 微信渠道配置（T004/T010）：前缀 {@code dianshi.wechat.*}。
 *
 * <p>AppSecret MUST 经环境变量/配置中心注入，禁止明文入仓、入业务库（宪法「密钥不入业务库」）。
 * 未配置 AppId/AppSecret 时微信登录端点返回明确错误（fail-fast 于调用时，而非启动时——
 * 不影响未启用微信的既有部署）。</p>
 */
@Component
@ConfigurationProperties(prefix = "dianshi.wechat")
public class WechatProperties {

    /** 小程序 AppID（环境变量 DIANSHI_WECHAT_APP_ID 注入）。 */
    private String appId = "";

    /** 小程序 AppSecret（环境变量 DIANSHI_WECHAT_APP_SECRET 注入，仅服务端使用）。 */
    private String appSecret = "";

    /** 微信支付入托管通道开关（research R1 合入闸门，默认关闭）。 */
    private boolean payEnabled = false;

    /** phone_hash 加盐盐值（生产必须覆盖；与 account_phone 同盐口径）。 */
    private String phoneSalt = "dianshi-dev-phone-salt";

    /** code2Session 服务地址（沙箱联调可切换）。 */
    private String apiBase = "https://api.weixin.qq.com";

    /** access_token 缓存提前刷新秒数（微信有效期 7200s，默认 100min 过期）。 */
    private long accessTokenTtlSeconds = 6000;

    public boolean configured() {
        return appId != null && !appId.isBlank() && appSecret != null && !appSecret.isBlank();
    }

    public String getAppId() {
        return appId;
    }

    public void setAppId(String appId) {
        this.appId = appId;
    }

    public String getAppSecret() {
        return appSecret;
    }

    public void setAppSecret(String appSecret) {
        this.appSecret = appSecret;
    }

    public boolean isPayEnabled() {
        return payEnabled;
    }

    public void setPayEnabled(boolean payEnabled) {
        this.payEnabled = payEnabled;
    }

    public String getPhoneSalt() {
        return phoneSalt;
    }

    public void setPhoneSalt(String phoneSalt) {
        this.phoneSalt = phoneSalt;
    }

    public String getApiBase() {
        return apiBase;
    }

    public void setApiBase(String apiBase) {
        this.apiBase = apiBase;
    }

    public long getAccessTokenTtlSeconds() {
        return accessTokenTtlSeconds;
    }

    public void setAccessTokenTtlSeconds(long accessTokenTtlSeconds) {
        this.accessTokenTtlSeconds = accessTokenTtlSeconds;
    }
}
