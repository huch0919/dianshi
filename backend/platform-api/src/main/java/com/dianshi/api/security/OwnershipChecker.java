package com.dianshi.api.security;

/**
 * 资源归属校验 SPI：业务模块实现并注册为 Spring Bean，
 * 由 OwnershipInterceptor 在 M3 订单/学生/需求资源访问时调用。
 */
public interface OwnershipChecker {

    /**
     * 是否负责校验该资源类型（如 order/student/demand）。
     */
    boolean supports(String resourceType);

    /**
     * 判断资源是否属于该账号。
     */
    boolean owns(String resourceType, String resourceNo, Long accountId);
}
