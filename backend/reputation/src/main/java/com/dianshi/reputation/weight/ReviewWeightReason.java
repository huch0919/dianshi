package com.dianshi.reputation.weight;

/**
 * 防刷降权原因码（T069，宪法 V「评价真实性」+ risk A5）。
 * <p>
 * 三类降权分支独立判定，命中即写入 {@code review.weight_bps} 与 {@code weight_reason}：
 * <ul>
 *   <li>{@code RELATED_PARTY}：关系链（同监护账号下的师生对互评），权重 2000 bps；</li>
 *   <li>{@code SAME_DEVICE}：同设备指纹（家长端与学生端共用设备提交），权重 2000 bps；</li>
 *   <li>{@code NO_FULFILLMENT}：无履约历史（评价时课次未消课），权重 0 bps（完全不计分）。</li>
 * </ul>
 */
public enum ReviewWeightReason {

    RELATED_PARTY("关系链互评"),
    SAME_DEVICE("同设备提交"),
    NO_FULFILLMENT("无履约历史");

    private final String description;

    ReviewWeightReason(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }

    /** 该原因对应的降权权重（bps）。 */
    public int weightBps() {
        return switch (this) {
            case RELATED_PARTY, SAME_DEVICE -> 2000;
            case NO_FULFILLMENT -> 0;
        };
    }
}
