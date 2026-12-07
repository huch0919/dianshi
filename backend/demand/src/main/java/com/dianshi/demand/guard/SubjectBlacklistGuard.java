package com.dianshi.demand.guard;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;

/**
 * 学科类黑名单拦截（T093，FR-036 / 宪法 VIII / 原则 VIII）：
 * 需求创建与订单创建双入口在落库前调用，命中 K12 学科类科目编码或应试关键词即拒绝
 * （422 {@code SUBJECT_NOT_ALLOWED}），调用方保证零写入。
 * <p>
 * 黑名单口径与 {@code subject_blacklist} 表（data-model）保持一致：本类内置默认集合，
 * 供无表环境与单测使用；命中判定对编码大小写/空白不敏感，对中文关键词做包含匹配。
 */
public final class SubjectBlacklistGuard {

    /** K12 学科类科目编码黑名单（大小写不敏感）。 */
    public static final Set<String> K12_SUBJECT_CODES = Set.of(
            "CHINESE", "MATH", "MATHEMATICS", "ENGLISH", "PHYSICS", "CHEMISTRY",
            "BIOLOGY", "HISTORY", "GEOGRAPHY", "POLITICS", "OLYMPIAD", "EXAM_PREP");

    /** 应试类关键词（对学习目标/需求文案做包含匹配）。 */
    public static final List<String> K12_KEYWORDS = List.of(
            "语文", "数学", "英语", "物理", "化学", "生物", "政治", "历史", "地理",
            "奥数", "中考", "高考", "应试", "刷题", "提分", "竞赛");

    private SubjectBlacklistGuard() {
    }

    /**
     * 断言科目与文案均未命中学科类黑名单。
     *
     * @param subjectCodes 需求/教师的科目编码
     * @param text         学习目标或需求文案（可空）
     * @throws BusinessException 422 {@code SUBJECT_NOT_ALLOWED}
     */
    public static void assertAllowed(Collection<String> subjectCodes, String text) {
        if (subjectCodes != null) {
            for (String code : subjectCodes) {
                if (isBlacklistedCode(code)) {
                    throw rejection("科目编码命中学科类黑名单：" + code.trim());
                }
            }
        }
        if (text != null && !text.isBlank()) {
            String normalized = text.replaceAll("\\s+", "");
            for (String keyword : K12_KEYWORDS) {
                if (normalized.contains(keyword)) {
                    throw rejection("需求文案命中学科类关键词：" + keyword);
                }
            }
        }
    }

    /** 编码是否属于黑名单（大小写/空白不敏感）。 */
    public static boolean isBlacklistedCode(String code) {
        if (code == null || code.isBlank()) {
            return false;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        return K12_SUBJECT_CODES.contains(normalized);
    }

    private static BusinessException rejection(String detail) {
        return new BusinessException(ErrorCode.SUBJECT_NOT_ALLOWED,
                "平台不承接 K12 学科类培训需求（" + detail + "）");
    }
}
