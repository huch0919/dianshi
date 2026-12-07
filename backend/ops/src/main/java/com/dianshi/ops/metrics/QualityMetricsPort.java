package com.dianshi.ops.metrics;

import java.time.Instant;

/**
 * 质量指标端口（T111 实现，T088 异常评价看板消费，保证口径同源）。
 */
public interface QualityMetricsPort {

    /** 统计 {@code since} 起的质量指标。 */
    QualityMetrics current(Instant since);
}
