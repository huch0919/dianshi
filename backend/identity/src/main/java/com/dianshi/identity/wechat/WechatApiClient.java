package com.dianshi.identity.wechat;

/**
 * 微信服务端 API 端口（T009）：真实实现走 HTTPS，测试注入假实现，不连真机。
 */
public interface WechatApiClient {

    /**
     * code2Session：用 wx.login 的 code 换取 openid/session_key。
     *
     * @param code wx.login() 返回的临时登录凭证
     * @return openid 与 session_key
     */
    WxSession code2Session(String code);

    /**
     * getPhoneNumber：用手机号动态令牌换取真实手机号。
     *
     * @param phoneCode getPhoneNumber 回调返回的 code
     * @return 手机号明文（仅在内存中流转，MUST NOT 落业务库）
     */
    String getPhoneNumber(String phoneCode);

    /** code2Session 结果。 */
    record WxSession(String openid, String sessionKey, String unionid) {
    }
}
