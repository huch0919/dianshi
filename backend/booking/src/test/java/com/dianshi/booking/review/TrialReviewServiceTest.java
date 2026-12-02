package com.dianshi.booking.review;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.dianshi.booking.domain.TrialLesson;
import com.dianshi.booking.domain.TrialLessonRepository;
import com.dianshi.booking.statemachine.TrialStates;
import com.dianshi.booking.web.ReviewCommand;
import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * T050：试课三方评价验收——三方各一条互不影响、同角色二次 409、非 COMPLETED 试课 409。
 */
class TrialReviewServiceTest {

    private TrialLessonRepository trialLessonRepository;
    private TrialReviewRepository trialReviewRepository;
    private TrialReviewService service;

    @BeforeEach
    void setUp() {
        trialLessonRepository = mock(TrialLessonRepository.class);
        trialReviewRepository = mock(TrialReviewRepository.class);
        service = new TrialReviewService(trialLessonRepository, trialReviewRepository);
        when(trialLessonRepository.findByTrialNo("TR1")).thenReturn(Optional.of(completedTrial()));
        AuditContext.set(555L, "GUARDIAN");
    }

    @AfterEach
    void tearDown() {
        AuditContext.clear();
    }

    @Test
    void threePartiesReviewIndependently() {
        ReviewCommand guardian = command("GUARDIAN");
        ReviewCommand student = command("STUDENT");
        ReviewCommand teacher = command("TEACHER");

        TrialReviewView first = service.submitReview("TR1", guardian);
        TrialReviewView second = service.submitReview("TR1", student);
        TrialReviewView third = service.submitReview("TR1", teacher);

        verify(trialReviewRepository, times(3)).insert(any(TrialReview.class));
        assertThat(first.reviewNo()).startsWith("RV");
        assertThat(first.reviewerRole()).isEqualTo("GUARDIAN");
        assertThat(second.reviewerRole()).isEqualTo("STUDENT");
        assertThat(third.reviewerRole()).isEqualTo("TEACHER");

        // listByTrial 返回三方各自记录，互不影响
        when(trialReviewRepository.findByTrialNo("TR1")).thenReturn(List.of(
                review("RV1", "GUARDIAN"), review("RV2", "STUDENT")));
        List<TrialReviewView> views = service.listByTrial("TR1");
        assertThat(views).extracting(TrialReviewView::reviewerRole)
                .containsExactly("GUARDIAN", "STUDENT");
        assertThat(views.get(0).scores()).containsEntry("clarity", 5);
    }

    @Test
    void duplicateReviewerRoleConflicts() {
        org.mockito.Mockito.doThrow(new DuplicateKeyException("uk_trial_reviewer"))
                .when(trialReviewRepository).insert(any(TrialReview.class));

        assertThatThrownBy(() -> service.submitReview("TR1", command("GUARDIAN")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(ex.getMessage()).contains("该角色已评价");
                });
    }

    @Test
    void onlyCompletedTrialIsReviewable() {
        TrialLesson booked = new TrialLesson(null, "TR2", 101L, 201L, null,
                Instant.parse("2026-12-02T10:00:00Z"), Instant.parse("2026-12-02T11:00:00Z"),
                "ONLINE", 7500L, TrialStates.BOOKED, true, null, null, null, null);
        when(trialLessonRepository.findByTrialNo("TR2")).thenReturn(Optional.of(booked));

        assertThatThrownBy(() -> service.submitReview("TR2", command("GUARDIAN")))
                .isInstanceOfSatisfying(BusinessException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(ex.getMessage()).contains("试课结束后才可评价");
                });
        assertThatThrownBy(() -> service.submitReview("TR-UNKNOWN", command("GUARDIAN")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        verify(trialReviewRepository, never()).insert(any(TrialReview.class));
    }

    @Test
    void fourDimensionScoresValidated() {
        Map<String, Integer> missing = new LinkedHashMap<>(fullScores());
        missing.remove("patience");
        assertThatThrownBy(() -> service.submitReview("TR1", new ReviewCommand("GUARDIAN", missing, null, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));

        Map<String, Integer> outOfRange = new LinkedHashMap<>(fullScores());
        outOfRange.put("clarity", 6);
        assertThatThrownBy(() -> service.submitReview("TR1", new ReviewCommand("GUARDIAN", outOfRange, null, null)))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));

        assertThatThrownBy(() -> service.submitReview("TR1", new ReviewCommand("ROBOT", fullScores(), null, null)))
                .as("评价方不在 GUARDIAN/STUDENT/TEACHER 白名单")
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    @Test
    void reviewerAccountAndProxyFlagCaptured() {
        service.submitReview("TR1", new ReviewCommand("STUDENT", fullScores(), "讲得清楚", Boolean.TRUE));

        ArgumentCaptor<TrialReview> captor = ArgumentCaptor.forClass(TrialReview.class);
        verify(trialReviewRepository).insert(captor.capture());
        TrialReview inserted = captor.getValue();
        assertThat(inserted.reviewerAccountId()).as("reviewer_account_id 取 AuditContext 当前账号").isEqualTo(555L);
        assertThat(inserted.reviewerRole()).isEqualTo("STUDENT");
        assertThat(inserted.proxyFlag()).isTrue();
        assertThat(inserted.trialNo()).isEqualTo("TR1");
        assertThat(inserted.scores()).isEqualTo(fullScores());
    }

    @Test
    void proxyFlagDefaultsToFalseWhenAbsent() {
        service.submitReview("TR1", command("TEACHER"));
        ArgumentCaptor<TrialReview> captor = ArgumentCaptor.forClass(TrialReview.class);
        verify(trialReviewRepository).insert(captor.capture());
        assertThat(captor.getValue().proxyFlag()).isFalse();
    }

    // ---------------------------------------------------------------- fixtures

    private static TrialLesson completedTrial() {
        return new TrialLesson(null, "TR1", 101L, 201L, null,
                Instant.parse("2026-12-02T10:00:00Z"), Instant.parse("2026-12-02T11:00:00Z"),
                "ONLINE", 7500L, TrialStates.COMPLETED, true, null, null, null, null);
    }

    private static ReviewCommand command(String role) {
        return new ReviewCommand(role, fullScores(), "讲得清楚", null);
    }

    private static Map<String, Integer> fullScores() {
        Map<String, Integer> scores = new LinkedHashMap<>();
        scores.put("clarity", 5);
        scores.put("patience", 4);
        scores.put("effectiveness", 5);
        scores.put("punctuality", 4);
        return scores;
    }

    private static TrialReview review(String reviewNo, String role) {
        return new TrialReview(1L, reviewNo, "TR1", role, 555L, fullScores(), "ok", false, Instant.now());
    }
}
