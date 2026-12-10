package com.dianshi.settlement.escrow;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.identity.wechat.WechatBindingRecord;
import com.dianshi.identity.wechat.WechatBindingRepository;
import com.dianshi.settlement.port.SettlementPort;

/**
 * 微信支付代收入托管用例（002 移动端 T040，R1 闸门）。
 *
 * <p>职责：按付款人账号反查 ACTIVE 微信绑定取 openid → 调用托管方代收下单 →
 * 映射为小程序 requestPayment 参数。资金不经过平台账户：支付结果只由托管方
 * DEPOSIT 回调推进既有 {@code CREATED→PAID→IN_ESCROW} 状态机。</p>
 *
 * <p>本类不标注 {@code @Service}：仅在 {@code dianshi.wechat.pay-enabled=true} 时由
 * {@code WechatPayConfig} 注册，闸门关闭时不存在该 bean（调用方返回 503）。</p>
 */
public class WechatEscrowCollectService {

    private final WechatEscrowPayClient payClient;
    private final WechatBindingRepository bindingRepository;

    public WechatEscrowCollectService(WechatEscrowPayClient payClient,
                                      WechatBindingRepository bindingRepository) {
        this.payClient = payClient;
        this.bindingRepository = bindingRepository;
    }

    /**
     * 取得小程序支付参数。
     *
     * @throws BusinessException 400 金额非法；409 账号未绑定微信；503 托管方未返回参数
     */
    public SettlementPort.WechatPayParams collect(String orderNo, long expectedAmountCents,
                                                  long payerAccountId, String idempotencyKey) {
        if (expectedAmountCents <= 0) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "订单金额非法：" + expectedAmountCents);
        }
        WechatBindingRecord binding = bindingRepository.findActiveByAccountId(payerAccountId)
                .filter(WechatBindingRecord::active)
                .orElseThrow(() -> new BusinessException(ErrorCode.CONFLICT,
                        "该账号未绑定微信，无法发起小程序支付"));
        WechatEscrowPayClient.PayOrder order = payClient.createPayOrder(
                new WechatEscrowPayClient.PayCommand(
                        orderNo, expectedAmountCents, binding.openid(), idempotencyKey));
        if (order == null) {
            throw new BusinessException(ErrorCode.SERVICE_UNAVAILABLE,
                    "托管方未返回微信支付参数");
        }
        return new SettlementPort.WechatPayParams(orderNo, order.timeStamp(), order.nonceStr(),
                order.packageValue(), order.signType(), order.paySign(), order.escrowTxnNo());
    }
}
