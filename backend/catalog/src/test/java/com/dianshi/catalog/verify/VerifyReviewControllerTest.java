package com.dianshi.catalog.verify;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.dianshi.catalog.domain.ApplicationRecord;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.audit.AuditOutcome;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.common.error.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T021：审核流接口（MockMvc standaloneSetup）+ 教师端归属校验（service 层组合）验收。
 */
class VerifyReviewControllerTest {

    private static final Instant SUBMITTED_AT = Instant.parse("2026-11-30T10:00:00Z");

    private VerifyReviewService verifyReviewService;
    private ApplicationQueryService applicationQueryService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        verifyReviewService = mock(VerifyReviewService.class);
        applicationQueryService = mock(ApplicationQueryService.class);
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new VerifyReviewController(applicationQueryService, verifyReviewService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper),
                        new StringHttpMessageConverter())
                .build();
        AuditContext.set(999L, "OPS");
    }

    @AfterEach
    void tearDown() {
        AuditContext.clear();
    }

    @Test
    void listPendingApplicationsReturnsWrappedViews() throws Exception {
        when(applicationQueryService.listByStatus("PENDING")).thenReturn(List.of(
                new ApplicationView("AP1", "PENDING", null, SUBMITTED_AT, "本科/计算机科学与技术", 5),
                new ApplicationView("AP2", "PENDING", null, SUBMITTED_AT.plusSeconds(60), "硕士/数学", 3)));

        mockMvc.perform(get("/v1/ops/verify/applications").param("status", "PENDING"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].applicationNo").value("AP1"))
                .andExpect(jsonPath("$.data[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data[0].education").value("本科/计算机科学与技术"))
                .andExpect(jsonPath("$.data[0].teachYears").value(5));
    }

    @Test
    void listApplicationsDefaultsToPendingWhenStatusMissing() throws Exception {
        when(applicationQueryService.listByStatus("PENDING")).thenReturn(List.of());

        mockMvc.perform(get("/v1/ops/verify/applications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    void approveReturnsOutcomeData() throws Exception {
        ApplicationView view = new ApplicationView("AP1", "APPROVED", null, SUBMITTED_AT, "本科", 5);
        when(verifyReviewService.approve(eq("AP1"), eq(999L)))
                .thenReturn(AuditOutcome.of("AP1", "PENDING", "APPROVED", null, view));

        mockMvc.perform(post("/v1/ops/verify/applications/AP1/approve"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.applicationNo").value("AP1"))
                .andExpect(jsonPath("$.data.status").value("APPROVED"));
    }

    @Test
    void rejectReturnsViewWithNonEmptyRejectReasons() throws Exception {
        ApplicationView view = new ApplicationView("AP1", "REJECTED",
                List.of("资质材料不清晰", "教龄证明缺失"), SUBMITTED_AT, "本科", 5);
        when(verifyReviewService.reject(eq("AP1"), anyList(), eq(999L)))
                .thenReturn(AuditOutcome.of("AP1", "PENDING", "REJECTED", "资质材料不清晰；教龄证明缺失", view));

        mockMvc.perform(post("/v1/ops/verify/applications/AP1/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsString(
                                new VerifyReviewController.RejectRequest(List.of("资质材料不清晰", "教龄证明缺失")))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.rejectReasons", hasSize(2)))
                .andExpect(jsonPath("$.data.rejectReasons[0]").value("资质材料不清晰"));

        assertThat(view.rejectReasons()).as("reject 后 ApplicationView.rejectReasons 必须非空").isNotEmpty();
    }

    @Test
    void illegalTransitionOnApproveReturns40904() throws Exception {
        when(verifyReviewService.approve(eq("AP-BAD"), eq(999L)))
                .thenThrow(new BusinessException(ErrorCode.ILLEGAL_STATE_TRANSITION, "不允许的状态迁移"));

        mockMvc.perform(post("/v1/ops/verify/applications/AP-BAD/approve"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(40904));
    }

    @Test
    void emptyReasonsOnRejectReturnsBadRequest() throws Exception {
        when(verifyReviewService.reject(eq("AP1"), anyList(), eq(999L)))
                .thenThrow(new BusinessException(ErrorCode.BAD_REQUEST, "驳回原因不能为空"));

        mockMvc.perform(post("/v1/ops/verify/applications/AP1/reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reasons\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40000));
    }

    // ------------------------------------------------ 教师端归属校验（service 层组合）

    @Test
    void ownershipMismatchIsForbidden() {
        TeacherRepository teacherRepository = mock(TeacherRepository.class);
        ApplicationQueryService queryService = new ApplicationQueryService(teacherRepository);
        when(teacherRepository.findApplicationByNo("AP-OTHER"))
                .thenReturn(Optional.of(new ApplicationRecord("AP-OTHER", 777L, "T777", "本科", 3,
                        List.of(), "REF-777", "REJECTED", List.of("材料模糊"), SUBMITTED_AT, null, null)));

        assertThatThrownBy(() -> queryService.getOwn("AP-OTHER", 888L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    void ownerCanReadOwnApplicationWithRejectReasons() {
        TeacherRepository teacherRepository = mock(TeacherRepository.class);
        ApplicationQueryService queryService = new ApplicationQueryService(teacherRepository);
        when(teacherRepository.findApplicationByNo("AP-MINE"))
                .thenReturn(Optional.of(new ApplicationRecord("AP-MINE", 777L, "T777", "本科", 3,
                        List.of(), "REF-777", "REJECTED", List.of("材料模糊"), SUBMITTED_AT, null, null)));

        ApplicationView view = queryService.getOwn("AP-MINE", 777L);

        assertThat(view.rejectReasons()).as("驳回后教师端回读的 rejectReasons 必须非空").isNotEmpty();
        assertThat(view.status()).isEqualTo("REJECTED");
    }

    @Test
    void unknownApplicationIsNotFoundForOwnerQuery() {
        TeacherRepository teacherRepository = mock(TeacherRepository.class);
        ApplicationQueryService queryService = new ApplicationQueryService(teacherRepository);
        when(teacherRepository.findApplicationByNo("AP-MISSING")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> queryService.getOwn("AP-MISSING", 777L))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }
}
