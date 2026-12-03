package com.dianshi.reputation.weight;

/**
 * 防刷风险信号源（T069，SPI 接口）。
 * <p>
 * 由 catalog（师生归属）、booking（履约状态）、identity（设备指纹）适配实现；
 * reputation 模块不直接依赖其他领域仓储，保持模块边界（宪法 VIII 合规边界 +
 * ArchUnit 依赖方向断言）。
 */
public interface ReviewRiskSignalProvider {

    /** 课次是否已消课（lesson.status ∈ {CONFIRMED, SETTLED}）。 */
    boolean hasFulfilledLesson(String lessonNo);

    /** 评价人与被评教师是否构成关系链互评（同监护账号下的师生对）。 */
    boolean isRelatedParty(long reviewerAccountId, long teacherId);

    /** 评价人与被评教师是否共用同一设备指纹（pii_device_fingerprint 命中）。 */
    boolean sharesDevice(long reviewerAccountId, long teacherId);
}
