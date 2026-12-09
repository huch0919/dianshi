package com.dianshi.ops.notify;

import java.util.Optional;

/**
 * 订阅消息接收人解析端口（002 移动端 T054）。
 *
 * <p>ops 按架构约束不得依赖 identity，故 openid 解析由 bootstrap 适配
 * （读 {@code wechat_binding} 的 ACTIVE 绑定）后经本端口注入。</p>
 */
public interface NotifyAudiencePort {

    /** 账号当前 ACTIVE 绑定的微信 openid；未绑定时返回 empty（该用户收不到订阅消息，属正常）。 */
    Optional<String> findOpenidByAccountId(long accountId);
}
