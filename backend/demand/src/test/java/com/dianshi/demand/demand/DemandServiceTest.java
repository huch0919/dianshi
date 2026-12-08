package com.dianshi.demand.demand;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import com.dianshi.demand.web.DemandCreateCommand;
import com.dianshi.identity.pii.GuardianConsentRecord;
import com.dianshi.identity.pii.GuardianConsentRepository;
import com.dianshi.identity.pii.GuardianConsentService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T030/T031/T032 服务层验收（Mockito，仓储全 mock）：
 * 未成年人同意门禁、授权落库与状态回显、必填/预算/线下地点校验、版本化与归属校验。
 */
class DemandServiceTest {

    private StudentProfileRepository studentRepository;
    private DemandProfileRepository demandRepository;
    private GuardianConsentRepository consentRepository;
    private DemandService service;

    @BeforeEach
    void setUp() {
        studentRepository = mock(StudentProfileRepository.class);
        demandRepository = mock(DemandProfileRepository.class);
        consentRepository = mock(GuardianConsentRepository.class);
        // 真实 GuardianConsentService + mock 仓储：consentRef 生成与 statusOf 走真实逻辑
        service = new DemandService(studentRepository, demandRepository,
                new GuardianConsentService(consentRepository, new ObjectMapper()), consentRepository);
        // createDemand 版本号顺延：mock 默认返回 0 → 新学生 version=1
        when(demandRepository.countByStudentId(anyLong())).thenReturn(0L);
        when(studentRepository.findByStudentNo(anyString())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        AuditContext.clear();
    }

    // ------------------------------------------------ 未成年人同意门禁（T030）

    @Test
    void minorWithoutConsentRejectedWithZeroWrites() {
        DemandCreateCommand cmd = new DemandCreateCommand(
                "ST0001", "PRIMARY", null,
                List.of("MATH_K12"), List.of("内向"), "巩固数学基础",
                10000L, 20000L,
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                "ONLINE", null);

        assertThatThrownBy(() -> service.createDemand(777L, cmd))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.MINOR_CONSENT_REQUIRED));

        verify(studentRepository, never()).insert(any(StudentProfile.class));
        verify(demandRepository, never()).insertNewVersion(any(DemandProfile.class));
        verify(consentRepository, never()).insert(any(GuardianConsentRecord.class));
    }

    @Test
    void minorUnconfirmedConsentRejectedWithZeroWrites() {
        DemandCreateCommand.GuardianConsent unconfirmed =
                new DemandCreateCommand.GuardianConsent(false, "pv-2026", "APP");
        DemandCreateCommand cmd = new DemandCreateCommand(
                "ST0001", "PRIMARY", unconfirmed,
                List.of("MATH_K12"), List.of("内向"), "巩固数学基础",
                10000L, 20000L,
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                "ONLINE", null);

        assertThatThrownBy(() -> service.createDemand(777L, cmd))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.MINOR_CONSENT_REQUIRED));

        verify(consentRepository, never()).insert(any(GuardianConsentRecord.class));
        verify(demandRepository, never()).insertNewVersion(any(DemandProfile.class));
    }

    @Test
    void minorConfirmedWritesConsentAndGrantsStatus() {
        when(studentRepository.insert(any(StudentProfile.class))).thenReturn(5L);
        when(demandRepository.insertNewVersion(any(DemandProfile.class))).thenReturn(100L);
        DemandCreateCommand cmd = minorCommand();

        DemandView view = service.createDemand(777L, cmd);

        assertThat(view.minorFlag()).isTrue();
        assertThat(view.consentStatus()).isEqualTo("GRANTED");
        assertThat(view.consentRef()).as("consentRef 必须回传").startsWith("GC");
        assertThat(view.demandNo()).startsWith("D");
        assertThat(view.version()).isEqualTo(1);
        assertThat(view.maskedFields()).isEmpty();
        assertThat(view.createdAt()).isNotNull();

        ArgumentCaptor<StudentProfile> studentCaptor = ArgumentCaptor.forClass(StudentProfile.class);
        verify(studentRepository).insert(studentCaptor.capture());
        assertThat(studentCaptor.getValue().consentRef()).isEqualTo(view.consentRef());
        assertThat(studentCaptor.getValue().personRef()).isEqualTo("PS-ST0001");
        assertThat(studentCaptor.getValue().nickname()).isEqualTo("学生0001");
        assertThat(studentCaptor.getValue().minorFlag()).isTrue();
        assertThat(studentCaptor.getValue().guardianAccountId()).isEqualTo(777L);

        ArgumentCaptor<DemandProfile> demandCaptor = ArgumentCaptor.forClass(DemandProfile.class);
        verify(demandRepository).insertNewVersion(demandCaptor.capture());
        assertThat(demandCaptor.getValue().studentId()).isEqualTo(5L);
        assertThat(demandCaptor.getValue().version()).isEqualTo(1);
        assertThat(demandCaptor.getValue().mode()).isEqualTo("ONLINE");
        assertThat(demandCaptor.getValue().locationRef()).isNull();

        ArgumentCaptor<GuardianConsentRecord> consentCaptor = ArgumentCaptor.forClass(GuardianConsentRecord.class);
        verify(consentRepository).insert(consentCaptor.capture());
        assertThat(consentCaptor.getValue().personRef()).isEqualTo("PS-ST0001");
    }

    /**
     * FR-036（2026-12-08 反转）：平台同时受理学科类与非学科类需求，科目不再被拦截。
     * 使用标准学科编码 MATH/CHINESE/ENGLISH（旧黑名单集合内的值）建档必须成功。
     */
    @Test
    void k12SchoolSubjectDemandsAreAcceptedWithoutBlacklistInterception() {
        when(studentRepository.insert(any(StudentProfile.class))).thenReturn(90L, 91L, 92L);
        when(demandRepository.insertNewVersion(any(DemandProfile.class))).thenReturn(900L, 901L, 902L);

        DemandCreateCommand math = new DemandCreateCommand("ST-K12-1", "PRIMARY",
                new DemandCreateCommand.GuardianConsent(true, "pv-2026", "APP"),
                List.of("MATH"), List.of("细致"), "同步数学培优",
                10000L, 20000L,
                List.of(Map.of("dayOfWeek", 3, "startTime", "18:00", "endTime", "20:00")),
                "ONLINE", null);
        DemandCreateCommand chinese = new DemandCreateCommand("ST-K12-2", "JUNIOR",
                new DemandCreateCommand.GuardianConsent(true, "pv-2026", "APP"),
                List.of("CHINESE"), List.of("活跃"), "语文阅读与写作",
                12000L, 22000L,
                List.of(Map.of("dayOfWeek", 6, "startTime", "09:00", "endTime", "11:00")),
                "OFFLINE", "39.9042,116.4074");
        DemandCreateCommand english = new DemandCreateCommand("ST-K12-3", "ADULT", null,
                List.of("ENGLISH"), List.of("独立"), "英语口语交流",
                15000L, 25000L,
                List.of(Map.of("dayOfWeek", 7, "startTime", "14:00", "endTime", "16:00")),
                "ONLINE", null);

        assertThat(service.createDemand(777L, math).demandNo()).startsWith("D");
        assertThat(service.createDemand(777L, chinese).demandNo()).startsWith("D");
        assertThat(service.createDemand(777L, english).demandNo()).startsWith("D");

        ArgumentCaptor<DemandProfile> captor = ArgumentCaptor.forClass(DemandProfile.class);
        verify(demandRepository, times(3)).insertNewVersion(captor.capture());
        assertThat(captor.getAllValues()).extracting(DemandProfile::weakSubjects)
                .containsExactly(List.of("MATH"), List.of("CHINESE"), List.of("ENGLISH"));
    }

    @Test
    void adultConsentNotRequiredAndNotWritten() {
        when(studentRepository.insert(any(StudentProfile.class))).thenReturn(6L);
        when(demandRepository.insertNewVersion(any(DemandProfile.class))).thenReturn(101L);
        DemandCreateCommand cmd = adultCommand();

        DemandView view = service.createDemand(777L, cmd);

        assertThat(view.minorFlag()).isFalse();
        assertThat(view.consentStatus()).isEqualTo("NOT_REQUIRED");
        assertThat(view.consentRef()).isNull();
        verify(consentRepository, never()).insert(any(GuardianConsentRecord.class));

        ArgumentCaptor<StudentProfile> studentCaptor = ArgumentCaptor.forClass(StudentProfile.class);
        verify(studentRepository).insert(studentCaptor.capture());
        assertThat(studentCaptor.getValue().minorFlag()).isFalse();
    }

    // ------------------------------------------------ 必填/取值校验（T032）

    @Test
    void budgetMaxBelowMinRejectedAsBadRequest() {
        DemandCreateCommand cmd = new DemandCreateCommand(
                adultCommand().studentNo(), adultCommand().gradeBand(), null,
                adultCommand().weakSubjects(), adultCommand().personalityTags(),
                adultCommand().learningGoal(), 20000L, 10000L,
                adultCommand().timeSlots(), adultCommand().mode(), adultCommand().locationHint());

        assertThatThrownBy(() -> service.createDemand(777L, cmd))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));

        verify(studentRepository, never()).insert(any(StudentProfile.class));
        verify(demandRepository, never()).insertNewVersion(any(DemandProfile.class));
    }

    @Test
    void offlineWithoutLocationHintRejectedAsBadRequest() {
        DemandCreateCommand cmd = new DemandCreateCommand(
                adultCommand().studentNo(), adultCommand().gradeBand(), null,
                adultCommand().weakSubjects(), adultCommand().personalityTags(),
                adultCommand().learningGoal(), adultCommand().budgetMin(), adultCommand().budgetMax(),
                adultCommand().timeSlots(), "OFFLINE", null);

        assertThatThrownBy(() -> service.createDemand(777L, cmd))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));

        verify(demandRepository, never()).insertNewVersion(any(DemandProfile.class));
    }

    @Test
    void offlineLocationHintStoredAsLocReferenceNotPlaintext() {
        when(studentRepository.insert(any(StudentProfile.class))).thenReturn(7L);
        when(demandRepository.insertNewVersion(any(DemandProfile.class))).thenReturn(102L);
        DemandCreateCommand cmd = new DemandCreateCommand(
                adultCommand().studentNo(), adultCommand().gradeBand(), null,
                adultCommand().weakSubjects(), adultCommand().personalityTags(),
                adultCommand().learningGoal(), adultCommand().budgetMin(), adultCommand().budgetMax(),
                adultCommand().timeSlots(), "OFFLINE", "北京市海淀区中关村大街1号");

        DemandView view = service.createDemand(777L, cmd);

        assertThat(view.locationHint()).isEqualTo("北京市海淀区中关村大街1号");
        ArgumentCaptor<DemandProfile> captor = ArgumentCaptor.forClass(DemandProfile.class);
        verify(demandRepository).insertNewVersion(captor.capture());
        assertThat(captor.getValue().locationRef())
                .as("业务库仅存 LOC- 前缀引用，不落明文地址")
                .startsWith("LOC-")
                .doesNotContain("中关村");
    }

    // ------------------------------------------------ 版本化与归属（T031）

    @Test
    void updateOwnershipMismatchForbidden() {
        AuditContext.set(888L, "GUARDIAN");
        when(demandRepository.findByDemandNoLatest("D100"))
                .thenReturn(Optional.of(demand(10L, "D100", 1)));
        when(studentRepository.findById(10L))
                .thenReturn(Optional.of(existingStudent(10L, 999L, "ADULT", false, null)));
        DemandCreateCommand cmd = adultCommand();

        assertThatThrownBy(() -> service.updateDemand("D100", cmd))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));

        verify(demandRepository, never()).deactivateOlder(anyLong(), eq(2));
        verify(demandRepository, never()).insertNewVersion(any(DemandProfile.class));
    }

    @Test
    void updateDeactivatesOldVersionAndInsertsNext() {
        AuditContext.set(999L, "GUARDIAN");
        when(demandRepository.findByDemandNoLatest("D100"))
                .thenReturn(Optional.of(demand(10L, "D100", 1)));
        when(studentRepository.findById(10L))
                .thenReturn(Optional.of(existingStudent(10L, 999L, "ADULT", false, null)));
        when(demandRepository.insertNewVersion(any(DemandProfile.class))).thenReturn(200L);

        DemandView view = service.updateDemand("D100", adultCommand());

        assertThat(view.demandNo()).isEqualTo("D100");
        assertThat(view.version()).isEqualTo(2);
        assertThat(view.consentStatus()).isEqualTo("NOT_REQUIRED");
        verify(demandRepository).deactivateOlder(10L, 2);
        ArgumentCaptor<DemandProfile> captor = ArgumentCaptor.forClass(DemandProfile.class);
        verify(demandRepository).insertNewVersion(captor.capture());
        assertThat(captor.getValue().version()).isEqualTo(2);
        assertThat(captor.getValue().studentId()).isEqualTo(10L);
    }

    @Test
    void updateMinorInheritsGrantedConsentFromStudentRecord() {
        AuditContext.set(999L, "GUARDIAN");
        String consentRef = "GC20261201090000000009";
        when(demandRepository.findByDemandNoLatest("D200"))
                .thenReturn(Optional.of(demand(11L, "D200", 3)));
        when(studentRepository.findById(11L))
                .thenReturn(Optional.of(existingStudent(11L, 999L, "PRIMARY", true, consentRef)));
        when(demandRepository.insertNewVersion(any(DemandProfile.class))).thenReturn(201L);
        when(consentRepository.findByConsentRef(consentRef))
                .thenReturn(Optional.of(new GuardianConsentRecord(consentRef, "PS-ST0001",
                        "{\"policyVersion\":\"pv-2026\",\"confirmed\":true}",
                        Instant.parse("2026-12-01T09:00:00Z"), null, "APP")));

        DemandView view = service.updateDemand("D200", minorCommand());

        assertThat(view.minorFlag()).isTrue();
        assertThat(view.consentStatus()).isEqualTo("GRANTED");
        assertThat(view.consentRef()).isEqualTo(consentRef);
        verify(demandRepository).deactivateOlder(11L, 4);
        assertThat(view.version()).isEqualTo(4);
    }

    @Test
    void updateUnknownDemandNoNotFound() {
        AuditContext.set(999L, "GUARDIAN");
        when(demandRepository.findByDemandNoLatest("D-MISSING")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.updateDemand("D-MISSING", adultCommand()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }

    @Test
    void createExistingStudentSkipsStudentInsert() {
        when(studentRepository.findByStudentNo("ST0009"))
                .thenReturn(Optional.of(existingStudent(9L, 777L, "ADULT", false, null)));
        when(demandRepository.insertNewVersion(any(DemandProfile.class))).thenReturn(103L);
        DemandCreateCommand cmd = new DemandCreateCommand(
                "ST0009", "ADULT", null,
                List.of("PHYSICS_K12"), List.of("开朗"), "冲刺高考物理",
                15000L, 25000L,
                List.of(Map.of("dayOfWeek", 6, "startTime", "09:00", "endTime", "11:00")),
                "ONLINE", null);

        DemandView view = service.createDemand(777L, cmd);

        verify(studentRepository, never()).insert(any(StudentProfile.class));
        assertThat(view.demandNo()).startsWith("D");
        assertThat(view.studentNo()).isEqualTo("ST0009");
    }

    // ------------------------------------------------ fixtures

    private static DemandCreateCommand minorCommand() {
        return new DemandCreateCommand("ST0001", "PRIMARY",
                new DemandCreateCommand.GuardianConsent(true, "pv-2026", "APP"),
                List.of("MATH_K12"), List.of("内向"), "巩固数学基础",
                10000L, 20000L,
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                "ONLINE", null);
    }

    private static DemandCreateCommand adultCommand() {
        return new DemandCreateCommand("ST0002", "ADULT", null,
                List.of("PHYSICS_K12"), List.of("开朗"), "冲刺高考物理",
                15000L, 25000L,
                List.of(Map.of("dayOfWeek", 6, "startTime", "09:00", "endTime", "11:00")),
                "ONLINE", null);
    }

    private static StudentProfile existingStudent(long id, long guardianAccountId, String gradeBand,
                                                  boolean minorFlag, String consentRef) {
        return new StudentProfile(id, "ST" + id, guardianAccountId, "PS-ST" + id,
                "学生" + id, gradeBand, null, minorFlag, consentRef, "ACTIVE",
                Instant.parse("2026-12-01T08:00:00Z"));
    }

    private static DemandProfile demand(long studentId, String demandNo, int version) {
        return new DemandProfile(null, demandNo, studentId, version,
                List.of("MATH_K12"), List.of("内向"), "巩固数学基础", 10000L, 20000L,
                List.of(Map.of("dayOfWeek", 1, "startTime", "18:00", "endTime", "20:00")),
                "ONLINE", null, true, "ACTIVE", null);
    }
}
