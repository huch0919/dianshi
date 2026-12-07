package com.dianshi.common.export;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;

/**
 * 域内导出端口令牌校验（plan D16）：仅 ops 导出任务持有 {@code X-Internal-Token}。
 * <p>未配置期望值或令牌不一致一律 401，避免默认放行。</p>
 */
public final class InternalTokenGuard {

    private InternalTokenGuard() {
    }

    /**
     * 校验内部令牌。
     *
     * @param provided 请求头 {@code X-Internal-Token}（可为空）
     * @param expected 配置的期望值（{@code dianshi.export.internal-token}）
     * @throws BusinessException 令牌缺失/不一致（401）
     */
    public static void assertValid(String provided, String expected) {
        if (expected == null || expected.isBlank() || provided == null
                || !MessageDigest.isEqual(provided.getBytes(StandardCharsets.UTF_8),
                expected.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "X-Internal-Token 无效");
        }
    }
}
