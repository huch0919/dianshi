package com.dianshi.identity.auth;

import java.time.Duration;
import java.util.Map;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenServiceTest {

    private static final String SECRET = "test-secret-0123456789abcdef-0123456789abcdef";

    private final JwtTokenService service = new JwtTokenService(SECRET);

    @Test
    void issueAndParseRoundTrip() {
        AuthPrincipal principal = new AuthPrincipal(42L, "AC20241201ABC", Role.TEACHER);

        String token = service.issue(principal, Duration.ofHours(1));
        AuthPrincipal parsed = service.parse(token);

        assertThat(parsed.accountId()).isEqualTo(42L);
        assertThat(parsed.accountNo()).isEqualTo("AC20241201ABC");
        assertThat(parsed.role()).isEqualTo(Role.TEACHER);
    }

    @Test
    void claimRoleMatchesIssuedRole() {
        for (Role role : Role.values()) {
            String token = service.issue(new AuthPrincipal(7L, "AC" + role, role), Duration.ofHours(1));

            assertThat(service.parse(token).role()).as("角色 %s", role).isEqualTo(role);
        }
    }

    @Test
    void expiredTokenRejectedAsUnauthorized() {
        String token = service.issue(new AuthPrincipal(1L, "AC1", Role.GUARDIAN), Duration.ofMillis(-1000));

        assertThatThrownBy(() -> service.parse(token))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.UNAUTHORIZED));
    }

    @Test
    void tamperedTokenRejectedAsUnauthorized() {
        String token = service.issue(new AuthPrincipal(1L, "AC1", Role.GUARDIAN), Duration.ofHours(1));
        // 只改签名末位字符可能因 base64url 低位 padding 位不改变解码结果，必须改中位字符
        String[] parts = token.split("\\.");
        int mid = parts[2].length() / 2;
        char flipped = parts[2].charAt(mid) == 'a' ? 'b' : 'a';
        String tampered = parts[0] + "." + parts[1] + "."
                + parts[2].substring(0, mid) + flipped + parts[2].substring(mid + 1);
        assertThat(tampered).isNotEqualTo(token);
        Map<String, String> variants = Map.of("签名被篡改", tampered, "伪造 token", "not-a-jwt");

        variants.forEach((name, value) -> assertThatThrownBy(() -> service.parse(value))
                .as(name)
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.UNAUTHORIZED)));
    }
}
