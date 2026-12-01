package com.dianshi.common.error;

import java.util.UUID;

import org.slf4j.MDC;

/**
 * 链路跟踪 ID。优先复用日志上下文中的 traceId，缺失时生成一个短 ID。
 */
public final class TraceIds {

    public static final String MDC_KEY = "traceId";

    private TraceIds() {
    }

    public static String current() {
        String traceId = MDC.get(MDC_KEY);
        if (traceId == null || traceId.isBlank()) {
            return UUID.randomUUID().toString().replace("-", "");
        }
        return traceId;
    }
}
