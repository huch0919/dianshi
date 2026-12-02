package com.dianshi.booking.app;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 下单审计组装辅助（T043）：真正的落痕由 platform-common 的 AuditAspect 在
 * createOrder（标注 {@code @Audited(action = "ORDER_CREATED", targetType = "ORDER")}）
 * 成功返回 AuditOutcome 时写入 audit_log；本类只负责把成交快照组织为审计 after 值
 * （单价/费率/档位，写后不回溯）。
 */
public final class OrderAuditListener {

    private OrderAuditListener() {
    }

    /** 审计 after 值：unit_price / platform_fee_bps / fee_tier（下单锁定的成交快照）。 */
    public static Map<String, Object> afterOrder(OrderView view) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("unit_price", view.unitPrice());
        after.put("platform_fee_bps", view.platformFeeBps());
        after.put("fee_tier", view.feeTier());
        return after;
    }
}
