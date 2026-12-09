package com.dianshi.ops.setting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.common.error.GlobalExceptionHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * T074 运营开关端点：读取全部规则、写入隐藏规则必须留审计。
 */
class SubjectVisibilityAdminControllerTest {

    private SubjectVisibilityAdminPort port;
    private AuditLogWriter auditLogWriter;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        port = mock(SubjectVisibilityAdminPort.class);
        auditLogWriter = mock(AuditLogWriter.class);
        mockMvc = MockMvcBuilders
                .standaloneSetup(new SubjectVisibilityAdminController(port, auditLogWriter))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        AuditContext.set(99L, "OPS");
    }

    @AfterEach
    void tearDown() {
        AuditContext.clear();
    }

    @Test
    @DisplayName("GET 返回当前全部可见性规则")
    void listReturnsRules() throws Exception {
        when(port.list()).thenReturn(List.of(rule("PHYSICS", "", "", false)));

        mockMvc.perform(get("/v1/ops/subject-visibility"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].subjectCode").value("PHYSICS"))
                .andExpect(jsonPath("$.data[0].visible").value(false));
    }

    @Test
    @DisplayName("PUT 隐藏科目并写 SUBJECT_VISIBILITY_UPDATE 审计")
    void updateHidesSubjectAndAudits() throws Exception {
        when(port.update(eq("PHYSICS"), eq("JUNIOR"), isNull(), eq(false)))
                .thenReturn(rule("PHYSICS", "JUNIOR", "", false));

        mockMvc.perform(put("/v1/ops/subject-visibility")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subjectCode\":\"PHYSICS\",\"gradeBand\":\"JUNIOR\",\"visible\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.visible").value(false));

        verify(auditLogWriter).append(eq(99L), eq("OPS"), eq("SUBJECT_VISIBILITY_UPDATE"),
                eq("PHYSICS@JUNIOR/*"), isNull(), any(String.class), isNull());
        assertThat(AuditContext.actorAccountId()).isEqualTo(99L);
    }

    private static SubjectVisibilityAdminPort.Rule rule(String code, String gradeBand, String region,
                                                       boolean visible) {
        return new SubjectVisibilityAdminPort.Rule(code, gradeBand, region, visible,
                Instant.parse("2026-12-09T00:00:00Z"));
    }
}
