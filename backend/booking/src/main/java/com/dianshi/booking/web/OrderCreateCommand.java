package com.dianshi.booking.web;

/**
 * 下单请求体（契约 POST /v1/orders：demandNo/teacherNo/packageLessons 必填，
 * packageLessons 1..200，expectedUnitPrice 可选用于明码价格校验）。
 */
public record OrderCreateCommand(
        String demandNo,
        String teacherNo,
        int packageLessons,
        Long expectedUnitPrice) {
}
