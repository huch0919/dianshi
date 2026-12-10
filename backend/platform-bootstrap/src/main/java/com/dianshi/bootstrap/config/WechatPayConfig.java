package com.dianshi.bootstrap.config;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.identity.wechat.WechatBindingRepository;
import com.dianshi.settlement.escrow.WechatEscrowCollectService;
import com.dianshi.settlement.escrow.WechatEscrowPayClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 微信支付入托管开关（002 移动端 T042，R1 合入闸门）。
 *
 * <p>{@code dianshi.wechat.pay-enabled=false}（默认）时本配置不加载，
 * {@link WechatEscrowCollectService} / {@link WechatEscrowPayClient} 均不存在，
 * settlement 端口返回 503，未验证代码不进入运行路径。</p>
 *
 * <p>注意开关名必须与 {@code application.yml} 的键一致（{@code dianshi.wechat.pay-enabled}）：
 * {@code @ConditionalOnProperty} 不做宽松绑定，写成 {@code dianshi.wechat.pay.enabled} 将永不命中。</p>
 *
 * <p>R1 验证通过前：托管的代收客户端没有真实实现，这里注册的桩直接抛 503
 * （等待托管方《支付通道与接口说明》与沙箱后替换为真实 HTTP 客户端）。</p>
 */
@Configuration
@ConditionalOnProperty(name = "dianshi.wechat.pay-enabled", havingValue = "true")
public class WechatPayConfig {

    @Bean
    public WechatEscrowPayClient wechatEscrowPayClient() {
        return command -> {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE,
                    "托管方微信代收接口尚未接入（等待 R1 接口文档与沙箱）");
        };
    }

    @Bean
    public WechatEscrowCollectService wechatEscrowCollectService(
            WechatEscrowPayClient wechatEscrowPayClient,
            WechatBindingRepository wechatBindingRepository) {
        return new WechatEscrowCollectService(wechatEscrowPayClient, wechatBindingRepository);
    }
}
