package com.dianshi.identity.wechat;

/**
 * wechat_binding 行记录（T008）。
 */
public record WechatBindingRecord(
        Long id,
        String bindingNo,
        String openid,
        String unionid,
        long accountId,
        String role,
        String phoneRef,
        String phoneHash,
        String status,
        java.time.Instant boundAt,
        java.time.Instant unboundAt,
        java.time.Instant createdAt,
        java.time.Instant updatedAt,
        long version) {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_UNBOUND = "UNBOUND";

    public boolean active() {
        return STATUS_ACTIVE.equals(status);
    }
}
