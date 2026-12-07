package com.dianshi.ops.metrics;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 质量指标事实端口（T111）：由 bootstrap 适配 booking/settlement/ops 数据，
 * ops 只读取聚合结果，不直连业务库。
 */
public interface QualityMetricsSignalPort {

    /** 已支付订单数（分母：退款率）。 */
    long paidOrders(Instant from, Instant to);

    /** 退款订单编号清单（分子：退款率，同时作为下钻清单）。 */
    List<String> refundedOrderNos(Instant from, Instant to);

    /** 某责任方在窗口内的爽约次数。 */
    long noShowCount(String party, Instant from, Instant to);

    /** 某责任方可归属课次数（分母：该方爽约率）。 */
    long attributableLessons(String party, Instant from, Instant to);

    /** 某责任方爽约课次编号清单（下钻）。 */
    List<String> noShowLessonNos(String party, Instant from, Instant to);

    /** 纠纷编号清单（分子：纠纷率，同时作为下钻清单）。 */
    List<String> disputeNos(Instant from, Instant to);

    /** 已完成订单数（分母：纠纷率）。 */
    long completedOrders(Instant from, Instant to);

    /** 已完课课次数（分母：一次消课成功率）。 */
    long finishedLessons(Instant from, Instant to);

    /** 一次确认成功（在确认截止前确认）的课次编号（分子 + 下钻）。 */
    List<String> firstConfirmSuccessLessonNos(Instant from, Instant to);

    /** 爽约责任方枚举值。 */
    List<String> noShowParties();

    /** 便捷入口：按责任方分组的爽约次数。 */
    default Map<String, Long> noShowCounts(Instant from, Instant to) {
        return noShowParties().stream()
                .collect(java.util.stream.Collectors.toMap(party -> party,
                        party -> noShowCount(party, from, to),
                        (a, b) -> a, java.util.LinkedHashMap::new));
    }
}
