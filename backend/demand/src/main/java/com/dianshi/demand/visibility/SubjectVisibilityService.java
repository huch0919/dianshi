package com.dianshi.demand.visibility;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.stereotype.Service;

/**
 * 科目入口可见性兜底开关（T074，R2 被拒时的运营兜底）。
 *
 * <p>读取侧供家长端渲染科目入口：同一科目若存在多条规则，取最具体的一条
 * （地区+学段 &gt; 仅学段/仅地区 &gt; 全局）；写入侧由运营端点经 bootstrap 适配调用。</p>
 */
@Service
public class SubjectVisibilityService {

    private final SubjectVisibilityRepository repository;

    public SubjectVisibilityService(SubjectVisibilityRepository repository) {
        this.repository = repository;
    }

    /** 全部规则（运营端查看）。 */
    public List<SubjectVisibilityEntry> list() {
        return repository.findAll();
    }

    /**
     * 计算指定学段/地区下应隐藏的科目集合。
     * 未传学段或地区时只匹配对应维度为「不限」的规则，避免过度隐藏。
     */
    public Set<String> hiddenSubjects(String gradeBand, String region) {
        String wantedGrade = gradeBand == null ? "" : gradeBand.trim();
        String wantedRegion = region == null ? "" : region.trim();

        Set<String> hidden = new LinkedHashSet<>();
        Map<String, SubjectVisibilityEntry> best = new HashMap<>();
        for (SubjectVisibilityEntry entry : repository.findAll()) {
            if (!matches(entry, wantedGrade, wantedRegion)) {
                continue;
            }
            // 覆盖语义：更具体的规则覆盖较宽规则，最后按最具体一条决定是否隐藏
            SubjectVisibilityEntry current = best.get(entry.subjectCode());
            if (current == null || entry.specificity() > current.specificity()) {
                best.put(entry.subjectCode(), entry);
            }
        }
        for (SubjectVisibilityEntry entry : best.values()) {
            if (!entry.visible()) {
                hidden.add(entry.subjectCode());
            }
        }
        return hidden;
    }

    /**
     * 写入/覆盖一条规则（运营操作，不直接暴露给家长端）。
     *
     * @param operator 操作账号，写入 updated_by 以支持追溯
     */
    public SubjectVisibilityEntry update(String subjectCode, String gradeBand, String region,
                                         boolean visible, Long operator) {
        if (subjectCode == null || subjectCode.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "subjectCode 不能为空");
        }
        SubjectVisibilityEntry entry = new SubjectVisibilityEntry(
                subjectCode.trim(),
                gradeBand == null ? "" : gradeBand.trim(),
                region == null ? "" : region.trim(),
                visible,
                operator,
                Instant.now());
        repository.upsert(entry, Instant.now());
        return entry;
    }

    private static boolean matches(SubjectVisibilityEntry entry, String gradeBand, String region) {
        boolean gradeOk = entry.gradeBand() == null || entry.gradeBand().isEmpty()
                || entry.gradeBand().equals(gradeBand);
        boolean regionOk = entry.region() == null || entry.region().isEmpty()
                || entry.region().equals(region);
        return gradeOk && regionOk;
    }
}
