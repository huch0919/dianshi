package com.dianshi.identity.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * HS256 JWT 签发与解析。密钥通过 dianshi.jwt.secret 配置，
 * dev 默认值仅供本地开发，生产必须覆盖为 ≥32 字节随机密钥。
 */
@Component
public class JwtTokenService {

    public static final String CLAIM_ACCOUNT_ID = "accountId";
    public static final String CLAIM_ROLE = "role";

    private final SecretKey secretKey;

    public JwtTokenService(
            @Value("${dianshi.jwt.secret:dianshi-dev-jwt-secret-key-please-change-me-32bytes-min}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalArgumentException("dianshi.jwt.secret 长度必须 ≥ 32 字节（HS256 要求）");
        }
        this.secretKey = new SecretKeySpec(bytes, "HmacSHA256");
    }

    public String issue(AuthPrincipal principal, Duration ttl) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(principal.accountNo())
                .claim(CLAIM_ACCOUNT_ID, principal.accountId())
                .claim(CLAIM_ROLE, principal.role().name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(secretKey, Jwts.SIG.HS256)
                .compact();
    }

    public AuthPrincipal parse(String token) {
        Claims claims;
        try {
            claims = Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (JwtException | IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "无效或已过期的登录凭证");
        }
        return new AuthPrincipal(
                readAccountId(claims),
                claims.getSubject(),
                readRole(claims));
    }

    private Long readAccountId(Claims claims) {
        Object value = claims.get(CLAIM_ACCOUNT_ID);
        return value instanceof Number number ? number.longValue() : null;
    }

    private Role readRole(Claims claims) {
        Object value = claims.get(CLAIM_ROLE);
        if (value instanceof String role) {
            try {
                return Role.valueOf(role);
            } catch (IllegalArgumentException ex) {
                throw new BusinessException(ErrorCode.UNAUTHORIZED, "无效的登录凭证角色");
            }
        }
        throw new BusinessException(ErrorCode.UNAUTHORIZED, "登录凭证缺少角色");
    }
}
