package com.dianshi.booking.domain;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;

/**
 * 费率档位表（T047）：下单时按教师档位锁定平台服务费基点，不随积分变化回溯。
 * <pre>
 * T1 → 1200 bps（12%）
 * T2 → 1000 bps（10%）
 * T3 → 800  bps（8%）
 * </pre>
 * 未知档位抛 422——契约未为下单声明 42200 专用码，沿用 DemandService 的做法：
 * {@link ErrorCode#MINOR_CONSENT_REQUIRED} 是平台唯一的 422 状态错误码，用它承载
 * 「取值校验失败」（HTTP 422），message 注明实际档位。
 */
public final class FeeTierTable {

    private FeeTierTable() {
    }

    /** 档位 → 平台服务费基点（800..1200，数据库 CHECK ck_order_fee_bps 兜底）。 */
    public static int feeBpsOf(String feeTier) {
        return switch (feeTier) {
            case "T1" -> 1200;
            case "T2" -> 1000;
            case "T3" -> 800;
            default -> throw new BusinessException(ErrorCode.MINOR_CONSENT_REQUIRED, "未知费率档位：" + feeTier);
        };
    }
}
