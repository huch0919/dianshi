package com.dianshi.demand.visibility;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T074 科目入口可见性：作用域匹配与「最具体规则覆盖」语义。
 */
class SubjectVisibilityServiceTest {

    private SubjectVisibilityRepository repository;
    private SubjectVisibilityService service;

    @BeforeEach
    void setUp() {
        repository = mock(SubjectVisibilityRepository.class);
        service = new SubjectVisibilityService(repository);
    }

    @Test
    @DisplayName("全局规则对任意学段/地区生效")
    void globalRuleAppliesEverywhere() {
        when(repository.findAll()).thenReturn(List.of(
                rule("PHYSICS", "", "", false)));

        assertThat(service.hiddenSubjects("PRIMARY", "")).containsExactly("PHYSICS");
        assertThat(service.hiddenSubjects("JUNIOR", "110000")).containsExactly("PHYSICS");
    }

    @Test
    @DisplayName("更具体的地区规则覆盖全局规则")
    void specificRegionRuleOverridesGlobal() {
        when(repository.findAll()).thenReturn(List.of(
                rule("PIANO", "", "", false),
                rule("PIANO", "", "110000", true)));

        assertThat(service.hiddenSubjects("", "110000")).isEmpty();
        assertThat(service.hiddenSubjects("", "310000")).containsExactly("PIANO");
    }

    @Test
    @DisplayName("学段规则只影响对应学段，未匹配学段的规则不误伤")
    void gradeRuleOnlyAffectsMatchingGrade() {
        when(repository.findAll()).thenReturn(List.of(
                rule("CHEMISTRY", "JUNIOR", "", false)));

        assertThat(service.hiddenSubjects("JUNIOR", "")).containsExactly("CHEMISTRY");
        assertThat(service.hiddenSubjects("PRIMARY", "")).isEmpty();
        // 未传学段时只应用「不限」规则，避免把特定学段的策略套用到所有学段
        assertThat(service.hiddenSubjects(null, null)).isEmpty();
    }

    @Test
    @DisplayName("visible=true 的规则视为可展示，不进隐藏集合")
    void visibleRuleIsNotHidden() {
        when(repository.findAll()).thenReturn(List.of(
                rule("SWIMMING", "", "", true)));

        Set<String> hidden = service.hiddenSubjects("PRIMARY", "");
        assertThat(hidden).isEmpty();
    }

    private static SubjectVisibilityEntry rule(String code, String gradeBand, String region, boolean visible) {
        return new SubjectVisibilityEntry(code, gradeBand, region, visible, 1L, Instant.parse("2026-12-09T00:00:00Z"));
    }
}
