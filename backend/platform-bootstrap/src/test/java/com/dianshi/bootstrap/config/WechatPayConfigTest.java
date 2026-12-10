package com.dianshi.bootstrap.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.dianshi.identity.wechat.WechatBindingRepository;
import com.dianshi.settlement.escrow.WechatEscrowCollectService;
import com.dianshi.settlement.escrow.WechatEscrowPayClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * T042 验收：微信支付入托管 bean 受 {@code dianshi.wechat.pay-enabled} 保护。
 *
 * <p>默认（未设置）不注册代收 bean；显式 true 时才注册，
 * 保证 R1 验证通过前未验证代码不进入运行路径。</p>
 */
class WechatPayConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(WechatPayConfig.class)
            .withBean(WechatBindingRepository.class,
                    () -> mock(WechatBindingRepository.class));

    @Test
    @DisplayName("默认关闭：不加载代收客户端与用例 bean")
    void payBeansAbsentByDefault() {
        runner.run(context -> {
            assertThat(context).doesNotHaveBean(WechatEscrowPayClient.class);
            assertThat(context).doesNotHaveBean(WechatEscrowCollectService.class);
        });
    }

    @Test
    @DisplayName("显式开启：注册代收客户端与用例 bean")
    void payBeansRegisteredWhenEnabled() {
        runner.withPropertyValues("dianshi.wechat.pay-enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(WechatEscrowPayClient.class);
                    assertThat(context).hasSingleBean(WechatEscrowCollectService.class);
                });
    }
}
