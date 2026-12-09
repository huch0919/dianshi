package com.dianshi.bootstrap.adapters;

import java.util.List;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.demand.visibility.SubjectVisibilityEntry;
import com.dianshi.demand.visibility.SubjectVisibilityService;
import com.dianshi.ops.setting.SubjectVisibilityAdminPort;
import org.springframework.stereotype.Component;

/**
 * 科目可见性运营开关适配（T074）：ops 不依赖 demand，由 bootstrap 组合两者。
 */
@Component
public class SubjectVisibilityAdminAdapter implements SubjectVisibilityAdminPort {

    private final SubjectVisibilityService subjectVisibilityService;

    public SubjectVisibilityAdminAdapter(SubjectVisibilityService subjectVisibilityService) {
        this.subjectVisibilityService = subjectVisibilityService;
    }

    @Override
    public List<Rule> list() {
        return subjectVisibilityService.list().stream().map(SubjectVisibilityAdminAdapter::toRule).toList();
    }

    @Override
    public Rule update(String subjectCode, String gradeBand, String region, boolean visible) {
        SubjectVisibilityEntry entry = subjectVisibilityService.update(
                subjectCode, gradeBand, region, visible, AuditContext.actorAccountId());
        return toRule(entry);
    }

    private static Rule toRule(SubjectVisibilityEntry entry) {
        return new Rule(entry.subjectCode(), entry.gradeBand(), entry.region(), entry.visible(),
                entry.updatedAt());
    }
}
