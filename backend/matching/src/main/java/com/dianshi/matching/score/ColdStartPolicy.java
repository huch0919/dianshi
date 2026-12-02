package com.dianshi.matching.score;

import com.dianshi.catalog.domain.Teacher;

/**
 * 冷启动判定（T036）。M2 平台尚无履约历史表（trial/order/lesson 效果数据未落地），
 * 一律返回中性分 0.5 且标记 coldStart=true，SIMILAR_EFFECT 特征据此取中性分；
 * M5 接入 credit_event 与订单效果数据后替换本类的判定逻辑（按教师历史同科目/同
 * 学段学员的消课与评价效果计算相似度分），方法签名保持不变。
 */
public final class ColdStartPolicy {

    /** 判定结果：neutralScore 为 0..1 中性分，coldStart 标记是否因数据不足降级。 */
    public record ColdStart(double neutralScore, boolean coldStart) {
    }

    private ColdStartPolicy() {
    }

    public static ColdStart apply(Teacher teacher) {
        return new ColdStart(0.5, true);
    }
}
