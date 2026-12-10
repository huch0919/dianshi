package com.dianshi.settlement.escrow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.identity.wechat.WechatBindingRecord;
import com.dianshi.identity.wechat.WechatBindingRepository;
import com.dianshi.settlement.port.SettlementPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * T040：微信支付代收下单用例（R1 闸门内，托管方客户端为桩/可注入）。
 *
 * <p>覆盖：ACTIVE 绑定取 openid → 代收下单 → 映射契约字段；未绑定 409；
 * 托管方无返回 503；金额非法 400。</p>
 */
@ExtendWith(MockitoExtension.class)
class WechatEscrowCollectServiceTest {

    private static final String ORDER_NO = "O202612100001";
    private static final long AMOUNT_CENTS = 120_000L;
    private static final long PAYER_ACCOUNT_ID = 200L;

    @Mock
    private WechatEscrowPayClient payClient;

    @Mock
    private WechatBindingRepository bindingRepository;

    private WechatEscrowCollectService service;

    @BeforeEach
    void setUp() {
        service = new WechatEscrowCollectService(payClient, bindingRepository);
    }

    @Test
    @DisplayName("ACTIVE 绑定 → 携带 openid 代收下单并映射小程序支付参数")
    void collectMapsPayParams() {
        when(bindingRepository.findActiveByAccountId(PAYER_ACCOUNT_ID))
                .thenReturn(Optional.of(activeBinding("openid-001")));
        when(payClient.createPayOrder(any(WechatEscrowPayClient.PayCommand.class)))
                .thenReturn(new WechatEscrowPayClient.PayOrder(
                        "1700000000", "nonce-1", "prepay_id=wx123", "RSA", "sign-1", "TXN-001"));

        SettlementPort.WechatPayParams params = service.collect(
                ORDER_NO, AMOUNT_CENTS, PAYER_ACCOUNT_ID, "idem-1");

        assertThat(params.orderNo()).isEqualTo(ORDER_NO);
        assertThat(params.timeStamp()).isEqualTo("1700000000");
        assertThat(params.nonceStr()).isEqualTo("nonce-1");
        assertThat(params.packageValue()).isEqualTo("prepay_id=wx123");
        assertThat(params.signType()).isEqualTo("RSA");
        assertThat(params.paySign()).isEqualTo("sign-1");
        assertThat(params.escrowTxnNo()).isEqualTo("TXN-001");
        verify(payClient).createPayOrder(argThat(command ->
                command.orderNo().equals(ORDER_NO)
                        && command.amountCents() == AMOUNT_CENTS
                        && command.payerOpenid().equals("openid-001")
                        && command.idempotencyKey().equals("idem-1")));
    }

    @Test
    @DisplayName("账号无 ACTIVE 微信绑定 → 409，且不调用托管方")
    void collectRejectsUnboundAccount() {
        when(bindingRepository.findActiveByAccountId(PAYER_ACCOUNT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.collect(ORDER_NO, AMOUNT_CENTS, PAYER_ACCOUNT_ID, "idem-1"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        verify(payClient, never()).createPayOrder(any());
    }

    @Test
    @DisplayName("托管方未返回支付参数 → 503")
    void collectHandlesMissingProviderResult() {
        when(bindingRepository.findActiveByAccountId(PAYER_ACCOUNT_ID))
                .thenReturn(Optional.of(activeBinding("openid-001")));
        when(payClient.createPayOrder(any())).thenReturn(null);

        assertThatThrownBy(() -> service.collect(ORDER_NO, AMOUNT_CENTS, PAYER_ACCOUNT_ID, "idem-1"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    @DisplayName("非正金额 → 400，且不调用托管方")
    void collectRejectsInvalidAmount() {
        assertThatThrownBy(() -> service.collect(ORDER_NO, 0L, PAYER_ACCOUNT_ID, "idem-1"))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        verify(payClient, never()).createPayOrder(any());
    }

    private static WechatBindingRecord activeBinding(String openid) {
        return new WechatBindingRecord(1L, "WB0001", openid, null, PAYER_ACCOUNT_ID, "GUARDIAN",
                "pr-1", "ph-1", WechatBindingRecord.STATUS_ACTIVE, null, null, null, null, 0L);
    }
}
