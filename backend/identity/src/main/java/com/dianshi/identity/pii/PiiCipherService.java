package com.dianshi.identity.pii;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Service;

/**
 * PII 字段级加解密服务（AES-256-GCM，密钥版本化以支持轮换）。
 *
 * <p>密文字节格式：{@code [1 字节 keyVersion][12 字节随机 nonce][密文 + 16 字节 GCM tag]}。
 * 加密总是使用当前配置的最大版本密钥；解密按密文头部的版本号选择密钥，
 * 旧版本密文在对应密钥仍保留时始终可解。
 *
 * <p>主密钥经 {@code dianshi.pii.master-keys} 配置（Map&lt;版本号, Base64 编码 32 字节密钥&gt;）；
 * 未配置时使用内置 dev 密钥（版本 1），保证无配置可跑，生产环境必须覆盖。
 */
@Service
@ConfigurationProperties(prefix = "dianshi.pii")
public class PiiCipherService {

    private static final int VERSION_BYTES = 1;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BYTES = 16;
    private static final int TAG_BITS = TAG_BYTES * 8;
    private static final int KEY_BYTES = 32;
    private static final int MAX_VERSION = 0xFF;

    /** dev 默认主密钥（版本 1，32 字节 Base64）：仅本地开发与单测使用。 */
    static final String DEFAULT_MASTER_KEY_V1 = "ZGlhbnNoaS1kZXYtbWFzdGVyLWtleS12MS0wMDAwMDA=";

    private final SecureRandom random = new SecureRandom();

    private Map<Integer, String> masterKeys = Map.of(1, DEFAULT_MASTER_KEY_V1);
    private volatile TreeMap<Integer, byte[]> decodedKeys;

    public PiiCipherService() {
    }

    public PiiCipherService(Map<Integer, String> masterKeys) {
        setMasterKeys(masterKeys);
    }

    public Map<Integer, String> getMasterKeys() {
        return masterKeys;
    }

    public void setMasterKeys(Map<Integer, String> masterKeys) {
        if (masterKeys == null || masterKeys.isEmpty()) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "PII 主密钥未配置（dianshi.pii.master-keys）");
        }
        this.masterKeys = Map.copyOf(masterKeys);
        this.decodedKeys = null;
    }

    /** 当前用于加密的密钥版本（配置中的最大版本号）。 */
    public int currentKeyVersion() {
        return keys().lastKey();
    }

    /**
     * 加密明文字段。plaintext 为 null 或空串时返回 null（对应可空列）。
     */
    public byte[] encrypt(String fieldName, String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return null;
        }
        int version = currentKeyVersion();
        byte[] key = keyFor(version);
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        byte[] cipherText;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, nonce));
            cipherText = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "PII 字段加密失败：" + fieldName, e);
        }
        byte[] out = new byte[VERSION_BYTES + NONCE_BYTES + cipherText.length];
        out[0] = (byte) version;
        System.arraycopy(nonce, 0, out, VERSION_BYTES, NONCE_BYTES);
        System.arraycopy(cipherText, 0, out, VERSION_BYTES + NONCE_BYTES, cipherText.length);
        return out;
    }

    /**
     * 解密密文字段。输入为 null 或空时返回 null；
     * 格式非法、密钥版本未知或 GCM 校验失败抛 {@link BusinessException}。
     */
    public String decrypt(byte[] ciphertext) {
        if (ciphertext == null || ciphertext.length == 0) {
            return null;
        }
        int headerLength = VERSION_BYTES + NONCE_BYTES;
        if (ciphertext.length < headerLength + TAG_BYTES) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "PII 密文格式非法：长度不足");
        }
        int version = ciphertext[0] & 0xFF;
        byte[] key = keyFor(version);
        byte[] nonce = Arrays.copyOfRange(ciphertext, VERSION_BYTES, headerLength);
        byte[] payload = Arrays.copyOfRange(ciphertext, headerLength, ciphertext.length);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, nonce));
            return new String(cipher.doFinal(payload), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException e) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "PII 密文校验失败（密钥不符或数据被篡改）", e);
        }
    }

    private byte[] keyFor(int version) {
        byte[] key = keys().get(version);
        if (key == null) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "PII 密钥版本未配置：" + version);
        }
        return key;
    }

    private TreeMap<Integer, byte[]> keys() {
        TreeMap<Integer, byte[]> cache = decodedKeys;
        if (cache == null) {
            cache = decodeMasterKeys(masterKeys);
            decodedKeys = cache;
        }
        return cache;
    }

    private static TreeMap<Integer, byte[]> decodeMasterKeys(Map<Integer, String> keysBase64) {
        TreeMap<Integer, byte[]> decoded = new TreeMap<>();
        for (Map.Entry<Integer, String> entry : keysBase64.entrySet()) {
            int version = entry.getKey();
            if (version < 1 || version > MAX_VERSION) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR,
                        "PII 主密钥版本必须在 1-" + MAX_VERSION + "：" + version);
            }
            byte[] key;
            try {
                key = Base64.getDecoder().decode(entry.getValue());
            } catch (IllegalArgumentException e) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR, "PII 主密钥 Base64 非法，版本 " + version, e);
            }
            if (key.length != KEY_BYTES) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR,
                        "PII 主密钥必须为 " + KEY_BYTES + " 字节 Base64，版本 " + version + " 实际 " + key.length);
            }
            decoded.put(version, key);
        }
        return decoded;
    }
}
