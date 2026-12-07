package com.dianshi.ops.risk;

import java.time.Instant;

/**
 * 评价风控信号端口（T088）：由 reputation / pii 域适配提供，ops 不跨域直查。
 */
public interface ReviewSignalPort {

    /**
     * 查询窗口内的评价信号。
     *
     * @param since 起始时间（含）
     */
    java.util.List<ReviewSignal> recentReviews(Instant since);

    /**
     * 单条评价的风控信号。
     *
     * @param reviewNo          评价业务编号
     * @param teacherNo         被评教师业务编号
     * @param reviewerAccountId 评价人账号
     * @param deviceId          设备指纹（可为 null）
     * @param relatedParty      是否关系链互评（亲属/关联交易）
     * @param fulfilled         是否对应已履约课次（false = 无履约评价）
     * @param createdAt         评价时间
     */
    record ReviewSignal(
            String reviewNo,
            String teacherNo,
            long reviewerAccountId,
            String deviceId,
            boolean relatedParty,
            boolean fulfilled,
            Instant createdAt) {
    }
}
