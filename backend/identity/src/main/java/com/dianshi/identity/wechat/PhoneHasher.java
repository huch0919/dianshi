package com.dianshi.identity.wechat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.springframework.stereotype.Component;

/**
 * 手机号加盐 SHA-256（T008/T012 共用，同一盐口径才能互查）。
 * 不可逆：仅用于等值查找（绑定冲突/二次放号/手机号→账号），MUST NOT 用于还原明文。
 */
@Component
public class PhoneHasher {

    private final WechatProperties properties;

    public PhoneHasher(WechatProperties properties) {
        this.properties = properties;
    }

    /** 计算 64 位十六进制摘要。 */
    public String hash(String phone) {
        if (phone == null || phone.isBlank()) {
            throw new IllegalArgumentException("phone 不能为空");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((properties.getPhoneSalt() + phone.trim()).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }
}
