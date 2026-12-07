package com.dianshi.ops.action;

/**
 * 在途课时包退款端口（T089）：由 booking 适配实现。
 * <p>冻结/清退教师后，其名下仍处于托管或部分消课的订单按未消课部分发起退款。</p>
 */
public interface InFlightRefundPort {

    /**
     * 对指定教师的在途订单按未消课部分发起退款。
     *
     * @param teacherNo 目标教师编号
     * @return 实际进入退款流程的订单数
     */
    int refundUnconsumedPackages(String teacherNo);
}
