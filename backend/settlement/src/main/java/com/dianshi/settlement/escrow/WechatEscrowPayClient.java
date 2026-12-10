package com.dianshi.settlement.escrow;

/**
 * 微信支付代收下单出站端口（002 移动端 T040，R1 闸门）。
 *
 * <p>由托管方适配实现：平台把「订单号/金额/付款人 openid/幂等键」交给托管方，
 * 托管方代收下单后返回可直接用于小程序 {@code wx.requestPayment} 的参数，
 * 支付结果仍由托管方回调既有 {@code POST /internal/escrow/deposit-callback} 推进。</p>
 *
 * <p>R1 验证通过（拿到托管方《支付通道与接口说明》与沙箱）前，本接口不提供真实实现：
 * {@code WechatPayConfig} 注册的桩实现直接抛 503，确保未验证代码不进入运行路径。</p>
 */
public interface WechatEscrowPayClient {

    /** 向托管方发起一笔微信支付代收下单。 */
    PayOrder createPayOrder(PayCommand command);

    /**
     * 代收下单请求。
     *
     * @param orderNo       平台订单号（与托管账户 1:1）
     * @param amountCents   应付金额（分），必须与托管账户 expected_total 一致
     * @param payerOpenid   付款人微信 openid（JSAPI 下单必需）
     * @param idempotencyKey 客户端幂等键（同一订单重试不得产生两笔代收）
     */
    record PayCommand(String orderNo, long amountCents, String payerOpenid, String idempotencyKey) {
    }

    /**
     * 托管方返回的小程序支付参数（契约 WechatPayParams）。
     *
     * @param packageValue 微信统一下单返回的 prepay 包（JSON 字段名固定为 package）
     * @param escrowTxnNo  托管方代收流水号，与订单 1:1 对账
     */
    record PayOrder(String timeStamp, String nonceStr, String packageValue,
                    String signType, String paySign, String escrowTxnNo) {
    }
}
