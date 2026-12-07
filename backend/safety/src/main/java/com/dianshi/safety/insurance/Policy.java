package com.dianshi.safety.insurance;

/**
 * 上门课次保单绑定（表 {@code policy_binding}，T082）。
 * <p>
 * 保费从平台服务费内列支，不额外向家长收费；账单上保费与服务费合计不得超过
 * {@code platform_fee_bps} 口径。
 *
 * @param id         主键
 * @param policyNo   保单号
 * @param lessonNo   课次业务编号
 * @param premiumFen 保费（分）
 * @param status     状态 BOUND/CANCELED
 */
public record Policy(Long id, String policyNo, String lessonNo, long premiumFen, Status status) {

    /** 保单状态。 */
    public enum Status {
        BOUND, CANCELED
    }
}
