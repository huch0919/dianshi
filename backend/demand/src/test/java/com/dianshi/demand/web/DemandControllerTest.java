package com.dianshi.demand.web;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.GlobalExceptionHandler;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import com.dianshi.demand.demand.DemandService;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import com.dianshi.identity.pii.GuardianConsentRecord;
import com.dianshi.identity.pii.GuardianConsentRepository;
import com.dianshi.identity.pii.GuardianConsentService;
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

import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T032 建档接口验收（MockMvc standaloneSetup + GlobalExceptionHandler）：
 * 真实 DemandService + mock 仓储——缺 budgetMax 返回 HTTP 422 且零写入；
 * 线上模式不要求地点，成功返回 201；PUT 生成新版本返回 200。
 */
class DemandControllerTest {

    private static final String MINOR_ONLINE_BODY = """
            {"studentNo":"ST0001","gradeBand":"PRIMARY",
             "guardianConsent":{"confirmed":true,"policyVersion":"pv-2026","channel":"APP"},
             "weakSubjects":["MATH_K12"],"personalityTags":["内向"],"learningGoal":"巩固数学基础",
             "budgetMin":10000,"budgetMax":20000,
             "timeSlots":[{"dayOfWeek":1,"startTime":"18:00","endTime":"20:00"}],
             "mode":"ONLINE"}
            """;
    private static final String MINOR_ONLINE_BODY_WITHOUT_BUDGET_MAX = """
            {"studentNo":"ST0001","gradeBand":"PRIMARY",
             "guardianConsent":{"confirmed":true,"policyVersion":"pv-2026","channel":"APP"},
             "weakSubjects":["MATH_K12"],"personalityTags":["内向"],"learningGoal":"巩固数学基础",
             "budgetMin":10000,
             "timeSlots":[{"dayOfWeek":1,"startTime":"18:00","endTime":"20:00"}],
             "mode":"ONLINE"}
            """;

    private StudentProfileRepository studentRepository;
    private DemandProfileRepository demandRepository;
    private GuardianConsentRepository consentRepository;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        studentRepository = mock(StudentProfileRepository.class);
        demandRepository = mock(DemandProfileRepository.class);
        consentRepository = mock(GuardianConsentRepository.class);
        DemandService service = new DemandService(studentRepository, demandRepository,
                new GuardianConsentService(consentRepository, new ObjectMapper()), consentRepository);
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mockMvc = MockMvcBuilders.standaloneSetup(new DemandController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper),
                        new StringHttpMessageConverter())
                .build();
        AuditContext.set(777L, "GUARDIAN");
    }

    @AfterEach
    void tearDown() {
        AuditContext.clear();
    }

    @Test
    void missingBudgetMaxReturns422WithoutAnyWrites() throws Exception {
        mockMvc.perform(post("/v1/demands")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MINOR_ONLINE_BODY_WITHOUT_BUDGET_MAX))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value(42200))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("budgetMax")));

        verify(studentRepository, never()).insert(any(StudentProfile.class));
        verify(demandRepository, never()).insertNewVersion(any(DemandProfile.class));
        verify(consentRepository, never()).insert(any(GuardianConsentRecord.class));
    }

    @Test
    void onlineWithoutLocationHintCreatedReturns201() throws Exception {
        when(studentRepository.findByStudentNo("ST0001")).thenReturn(Optional.empty());
        when(studentRepository.insert(any(StudentProfile.class))).thenReturn(5L);
        when(demandRepository.insertNewVersion(any(DemandProfile.class))).thenReturn(100L);

        mockMvc.perform(post("/v1/demands")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MINOR_ONLINE_BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.demandNo").value(startsWith("D")))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.minorFlag").value(true))
                .andExpect(jsonPath("$.data.consentStatus").value("GRANTED"))
                .andExpect(jsonPath("$.data.consentRef").value(startsWith("GC")))
                .andExpect(jsonPath("$.data.mode").value("ONLINE"))
                .andExpect(jsonPath("$.data.locationHint").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.maskedFields.length()").value(0))
                .andExpect(jsonPath("$.data.createdAt").exists());

        verify(studentRepository).insert(any(StudentProfile.class));
        verify(demandRepository).insertNewVersion(any(DemandProfile.class));
        verify(consentRepository).insert(any(GuardianConsentRecord.class));
    }

    @Test
    void updateDemandReturns200WithIncrementedVersion() throws Exception {
        when(demandRepository.findByDemandNoLatest("D20261201000000000001"))
                .thenReturn(Optional.of(new DemandProfile(1L, "D20261201000000000001", 5L, 1,
                        List.of("MATH_K12"), List.of("内向"), "巩固数学基础", 10000L, 20000L,
                        List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                        "ONLINE", null, true, "ACTIVE", null)));
        when(studentRepository.findById(5L))
                .thenReturn(Optional.of(new StudentProfile(5L, "ST0001", 777L, "PS-ST0001",
                        "学生0001", "PRIMARY", null, true, "GC20261201090000000001", "ACTIVE", null)));
        when(consentRepository.findByConsentRef("GC20261201090000000001"))
                .thenReturn(Optional.of(new GuardianConsentRecord("GC20261201090000000001", "PS-ST0001",
                        "{\"policyVersion\":\"pv-2026\",\"confirmed\":true}",
                        java.time.Instant.parse("2026-12-01T09:00:00Z"), null, "APP")));
        when(demandRepository.insertNewVersion(any(DemandProfile.class))).thenReturn(101L);

        mockMvc.perform(put("/v1/demands/D20261201000000000001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(MINOR_ONLINE_BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.demandNo").value("D20261201000000000001"))
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.consentStatus").value("GRANTED"))
                .andExpect(jsonPath("$.data.consentRef").value("GC20261201090000000001"));

        verify(demandRepository).deactivateOlder(5L, 2);
        verify(demandRepository).insertNewVersion(any(DemandProfile.class));
    }
}
