package com.dianshi.bootstrap.adapters;

import java.util.Optional;

import com.dianshi.ops.notify.NotifyAudiencePort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 订阅消息接收人适配（002 移动端 T054/T055）：账号 → 当前 ACTIVE 微信 openid。
 *
 * <p>ops 不依赖 identity（架构边界），openid 解析集中在此适配层。</p>
 */
@Component
public class WechatNotifyAudienceAdapter implements NotifyAudiencePort {

    private final JdbcTemplate jdbcTemplate;

    public WechatNotifyAudienceAdapter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Optional<String> findOpenidByAccountId(long accountId) {
        return jdbcTemplate.query("""
                SELECT openid FROM wechat_binding WHERE account_id = ? AND status = 'ACTIVE' LIMIT 1
                """, (rs, rowNum) -> rs.getString("openid"), accountId).stream().findFirst();
    }
}
