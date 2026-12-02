package com.dianshi.settlement.escrow;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * X-Escrow-Signature 验签器（契约 internal-escrow-api.yaml）：
 * 签名串 = {@code t=<unix秒>,n=<nonce>,v1=<hex(hmac_sha256(secret, t.n.rawBody))>}。
 * 时间戳容差 5 分钟；nonce 在容差窗口内不可重复（内存 10min TTL）；恒等时间比较防时序攻击。
 * 校验失败统一抛 {@link ErrorCode#UNAUTHORIZED}（GlobalExceptionHandler → 401）。
 * /internal/** 无 JWT（AuthInterceptor 只拦 /v1/**），安全由验签承担；mTLS 在网关层终结。
 */
@Component
public class EscrowSignatureVerifier {

    static final long TIMESTAMP_TOLERANCE_SECONDS = 300;
    static final Duration NONCE_TTL = Duration.ofMinutes(10);
    static final String UNAUTHORIZED_MESSAGE = "签名缺失、过期或校验失败";

    private final byte[] secret;
    private final Map<String, Long> seenNonces = new ConcurrentHashMap<>();

    public EscrowSignatureVerifier(
            @Value("${dianshi.escrow.callback-secret:dianshi-escrow-dev-secret-0123456789abcdef}") String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 校验回调签名：格式 → 时间戳容差 → HMAC 恒等比较 → nonce 防重放。
     * nonce 仅在签名通过后占用，避免恶意请求烧掉合作方 nonce。
     *
     * @param signatureHeader X-Escrow-Signature 头（可空）
     * @param rawBody         原始请求体
     */
    public void verify(String signatureHeader, String rawBody) {
        if (signatureHeader == null || signatureHeader.isBlank()) {
            throw unauthorized();
        }
        Map<String, String> parts = parseHeader(signatureHeader);
        String timestampText = parts.get("t");
        String nonce = parts.get("n");
        String signature = parts.get("v1");
        if (timestampText == null || nonce == null || nonce.isBlank() || signature == null) {
            throw unauthorized();
        }
        long timestamp;
        try {
            timestamp = Long.parseLong(timestampText);
        } catch (NumberFormatException ex) {
            throw unauthorized();
        }
        long now = Instant.now().getEpochSecond();
        if (Math.abs(now - timestamp) > TIMESTAMP_TOLERANCE_SECONDS) {
            throw unauthorized();
        }
        String expected = hmacSha256Hex(timestamp + "." + nonce + "." + rawBody);
        if (!MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.US_ASCII),
                signature.toLowerCase().getBytes(StandardCharsets.US_ASCII))) {
            throw unauthorized();
        }
        if (!claimNonce(nonce)) {
            throw unauthorized();
        }
    }

    private boolean claimNonce(String nonce) {
        long now = System.currentTimeMillis();
        synchronized (seenNonces) {
            seenNonces.values().removeIf(expiry -> expiry < now);
            return seenNonces.putIfAbsent(nonce, now + NONCE_TTL.toMillis()) == null;
        }
    }

    private Map<String, String> parseHeader(String header) {
        Map<String, String> parts = new HashMap<>();
        for (String segment : header.split(",")) {
            int eq = segment.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            parts.put(segment.substring(0, eq).trim(), segment.substring(eq + 1).trim());
        }
        return parts;
    }

    private String hmacSha256Hex(String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            byte[] digest = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC-SHA256 计算失败", ex);
        }
    }

    private BusinessException unauthorized() {
        return new BusinessException(ErrorCode.UNAUTHORIZED, UNAUTHORIZED_MESSAGE);
    }
}
