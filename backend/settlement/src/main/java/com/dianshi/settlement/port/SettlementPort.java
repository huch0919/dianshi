package com.dianshi.settlement.port;

/**
 * settlement 对 booking 暴露的最小端口（plan：booking ──► settlement(port)）。
 * <p>
 * booking 只经本端口与资金上下文交互，禁止直连资金表；settlement 的实现保证幂等：
 * 同一 {@code orderNo} 重复建账返回既有账户 id，同一 {@code trialNo} 重复申请退款返回既有退款单。
 * </p>
 */
public interface SettlementPort {

    /**
     * 订单创建时开立托管账户（T048 建账）。settlement 不读 ds_domain，
     * 因此期望总额由 booking 在建账时写入，供托管回调金额一致性校验（T099）。
     *
     * @return 托管账户 id
     */
    long openEscrowAccount(String orderNo, long expectedTotalCents);

    /**
     * 试课退款申请（T049，首课不满意全额退款，无需举证）。
     * settlement 以 {@code trialNo:refund} 为幂等键创建 refund_record（状态 PROCESSING），
     * 实际退款结果由托管方 refund-callback 异步驱动（T100 完成终态推进）。
     */
    RefundTicket requestTrialRefund(String trialNo, long amountCents, String reasonCode);

    /**
     * 退款受理回执。status 为 settlement 侧 refund_record 的当前状态
     * （PROCESSING = 已受理待托管方回调）。
     */
    record RefundTicket(String refundNo, long amount, String status) {
    }

    /**
     * 未消课部分退款申请（T061）。booking 以订单快照计算可退金额（剩余课时 × unit_price，
     * 待仲裁课次金额不返还），settlement 以 {@code orderNo:refund} 为幂等键创建 refund_record
     * （状态 PROCESSING），实际退款结果由托管方 refund-callback 异步驱动（T100）。
     */
    RefundTicket requestPartialRefund(String orderNo, long amountCents, String reasonCode);

    /**
     * 教师收入明细查询（T063 / 契约 GET /v1/teacher/earnings）。
     * settlement 不读业务库，booking 先按 teacher 定位自己的订单号集合再经本端口取资金行。
     */
    java.util.List<EarningLine> listEarnings(java.util.Collection<String> orderNos);

    /**
     * 发起微信支付入托管代收（002 移动端 T040/T041，R1 闸门）。
     *
     * <p>由 settlement 解析付款人 openid 并调用托管方代收下单，返回小程序 requestPayment 参数；
     * 支付结果只由托管方回调推进（既有 DEPOSIT 链路），本方法不改订单状态。
     * 闸门关闭（{@code dianshi.wechat.pay-enabled=false}）时抛 503。</p>
     *
     * @param payerAccountId 当前登录家长账号（用于反查 ACTIVE 微信绑定）
     */
    WechatPayParams requestWechatPayParams(String orderNo, long expectedAmountCents,
                                           long payerAccountId, String idempotencyKey);

    /**
     * 小程序 requestPayment 参数（契约 WechatPayParams）。
     *
     * <p>{@code package} 是 Java 关键字，字段用 {@code packageValue} 承载，
     * 通过 {@link com.fasterxml.jackson.annotation.JsonProperty} 保证对外 JSON 键名仍为 {@code package}。</p>
     */
    record WechatPayParams(String orderNo,
                           String timeStamp,
                           String nonceStr,
                           @com.fasterxml.jackson.annotation.JsonProperty("package") String packageValue,
                           String signType,
                           String paySign,
                           String escrowTxnNo) {
    }

    /** 台账收入行：gross = 课时金额，platformFee = 服务费，net = 教师到手（均为分）。 */
    record EarningLine(String ledgerNo,
                       String orderNo,
                       String lessonNo,
                       long grossAmount,
                       long platformFee,
                       long netAmount,
                       java.time.Instant settledAt) {
    }
}
