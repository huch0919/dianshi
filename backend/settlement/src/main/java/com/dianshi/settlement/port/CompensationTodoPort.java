package com.dianshi.settlement.port;

/**
 * 人工补偿待办端口（T112）：settlement 发现退款连续失败需要人工介入时，
 * 通过本端口在运营侧生成 ops_case（settlement 不直连运营库）。
 * 实现由 ops 模块提供（OpsCaseService）。
 */
public interface CompensationTodoPort {

    /**
     * 生成退款人工补偿工单；同一退款单存在未关闭工单时返回既有工单号（不重复补单）。
     *
     * @param refundNo 退款单号
     * @param failCode 最近一次失败原因码
     * @return 工单号
     */
    String openRefundCompensation(String refundNo, String failCode);
}
