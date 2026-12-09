package com.dianshi.ops.notify;

import java.util.Map;

/**
 * 微信订阅消息下发端口（002 移动端 T014）。
 *
 * <p>一次授权一次下发：调用方必须先取得 PENDING 票据并在成功后 {@code markSent} 核销。
 * 实现返回 false 表示微信拒绝或网络失败，调用方置 FAILED 并记录原因，
 * MUST NOT 回滚或阻塞业务状态推进（FR-115/AC3）。</p>
 */
public interface WxTemplateClient {

    /**
     * 下发订阅消息。
     *
     * @param openid     接收人 OpenID
     * @param templateId 模板 ID（来自配置中心）
     * @param data       模板数据，键为微信模板字段名（如 thing1/time2）
     * @param page       点击跳转的小程序页面（可空）
     * @return true 表示微信受理成功
     */
    boolean send(String openid, String templateId, Map<String, String> data, String page);
}
