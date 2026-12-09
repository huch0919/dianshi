package com.dianshi.ops.setting;

import java.time.Instant;
import java.util.List;

/**
 * 科目可见性运营开关端口（T074）。
 * ops 不得依赖业务模块（ArchUnit），由 bootstrap 适配到 demand 的可见性服务。
 */
public interface SubjectVisibilityAdminPort {

    List<Rule> list();

    Rule update(String subjectCode, String gradeBand, String region, boolean visible);

    /** 单条可见性规则；{@code gradeBand}/{@code region} 为空表示不限。 */
    record Rule(String subjectCode, String gradeBand, String region, boolean visible, Instant updatedAt) {
    }
}
