package com.dianshi.identity.pii;

import java.util.Arrays;
import java.util.Base64;
import java.util.Map;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PiiCipherServiceTest {

    private final PiiCipherService service = new PiiCipherService();

    /** 生成 32 字节固定内容密钥的 Base64，fill 为填充字节。 */
    private static String keyBase64(int fill) {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) fill);
        return Base64.getEncoder().encodeToString(key);
    }

    @Test
    void roundTripWithDefaultDevKey() {
        assertThat(service.currentKeyVersion()).isEqualTo(1);

        byte[] ciphertext = service.encrypt("phone", "13800138000");

        assertThat(ciphertext[0] & 0xFF).isEqualTo(1);
        assertThat(service.decrypt(ciphertext)).isEqualTo("13800138000");
    }

    @Test
    void samePlaintextYieldsDifferentCiphertexts() {
        byte[] first = service.encrypt("phone", "13800138000");
        byte[] second = service.encrypt("phone", "13800138000");

        assertThat(first).isNotEqualTo(second);
        assertThat(service.decrypt(first)).isEqualTo("13800138000");
        assertThat(service.decrypt(second)).isEqualTo("13800138000");
    }

    @Test
    void anyTamperedByteFailsDecryption() {
        byte[] ciphertext = service.encrypt("id_card", "110101199003078515");

        for (int i = 0; i < ciphertext.length; i++) {
            byte[] tampered = ciphertext.clone();
            tampered[i] ^= 0x01;
            int position = i;
            assertThatThrownBy(() -> service.decrypt(tampered))
                    .as("篡改第 %d 字节后应解密失败", position)
                    .isInstanceOf(BusinessException.class);
        }
    }

    @Test
    void keyVersioningEncryptsWithNewestAndDecryptsOlder() {
        PiiCipherService rotated = new PiiCipherService(Map.of(
                1, keyBase64(0x11),
                2, keyBase64(0x22),
                3, keyBase64(0x33)));
        assertThat(rotated.currentKeyVersion()).isEqualTo(3);

        // 新密钥（版本 3）加密后可解，密文头部版本号为 3
        byte[] v3Ciphertext = rotated.encrypt("id_card", "110101199003078515");
        assertThat(v3Ciphertext[0] & 0xFF).isEqualTo(3);
        assertThat(rotated.decrypt(v3Ciphertext)).isEqualTo("110101199003078515");

        // 轮换前用旧版本密钥加密的密文仍可解（密文头部版本号为 1）
        PiiCipherService legacy = new PiiCipherService(Map.of(1, keyBase64(0x11)));
        byte[] v1Ciphertext = legacy.encrypt("id_card", "110101199003078515");
        assertThat(v1Ciphertext[0] & 0xFF).isEqualTo(1);
        assertThat(rotated.decrypt(v1Ciphertext)).isEqualTo("110101199003078515");
    }

    @Test
    void unknownKeyVersionOrWrongKeyFailsDecryption() {
        PiiCipherService v3 = new PiiCipherService(Map.of(3, keyBase64(0x33)));
        byte[] v3Ciphertext = v3.encrypt("phone", "13800138000");

        // 只保留版本 2 的服务解不了版本 3 的密文
        PiiCipherService v2 = new PiiCipherService(Map.of(2, keyBase64(0x22)));
        assertThatThrownBy(() -> v2.decrypt(v3Ciphertext))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));

        // 版本相同但密钥内容不同 → GCM 校验失败
        PiiCipherService differentKey = new PiiCipherService(Map.of(3, keyBase64(0x44)));
        assertThatThrownBy(() -> differentKey.decrypt(v3Ciphertext))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));
    }

    @Test
    void nullAndEmptyPlaintextEncryptToNull() {
        assertThat(service.encrypt("phone", null)).isNull();
        assertThat(service.encrypt("phone", "")).isNull();
        assertThat(service.decrypt(null)).isNull();
        assertThat(service.decrypt(new byte[0])).isNull();
    }

    @Test
    void invalidKeyConfigRejected() {
        // 密钥长度不是 32 字节：首次使用（触发解码）时抛出
        PiiCipherService badLength = new PiiCipherService(
                Map.of(1, Base64.getEncoder().encodeToString(new byte[16])));
        assertThatThrownBy(() -> badLength.encrypt("phone", "x"))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR));

        // 空密钥表：设置时即抛出
        assertThatThrownBy(() -> new PiiCipherService(Map.of()))
                .isInstanceOf(BusinessException.class);
    }
}
