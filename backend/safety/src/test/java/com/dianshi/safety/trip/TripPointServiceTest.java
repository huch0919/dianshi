package com.dianshi.safety.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * 002 移动端 T062：位置点上报与读取的最小暴露约束。
 *
 * <ul>
 *   <li>±2h 时间窗越界拒绝（防批量回填历史轨迹）；</li>
 *   <li>非本人课次 403；point_type / source 白名单；</li>
 *   <li>家长仅可读本课次；坐标被保留期清理后不再展示（US4-AC2）。</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
class TripPointServiceTest {

    private static final String LESSON_NO = "L002";
    private static final long TEACHER = 10L;
    private static final long GUARDIAN = 20L;
    private static final Instant START = Instant.parse("2026-12-10T10:00:00Z");
    private static final Instant END = Instant.parse("2026-12-10T12:00:00Z");

    @Mock
    private TripPointRepository repository;

    @Mock
    private TripSharePort tripSharePort;

    private TripPointService service;

    @BeforeEach
    void setUp() {
        LessonAccessPort accessPort = lessonNo -> Optional.of(
                new LessonAccessPort.LessonAccess(TEACHER, GUARDIAN, START, END));
        service = new TripPointService(repository, accessPort, tripSharePort);
    }

    @Test
    @DisplayName("课次时段内上报成功，落库并可回读")
    void recordWithinWindow() {
        when(repository.insert(any(TripPoint.class))).thenReturn(1L);

        TripPoint point = service.record(LESSON_NO, TEACHER,
                new TripPointService.PointCommand("DEPART", 39.9, 116.4, 15, "DEVICE", START.plusSeconds(60)));

        assertThat(point.pointNo()).startsWith("TP");
        assertThat(point.pointType()).isEqualTo("DEPART");
        assertThat(point.source()).isEqualTo("DEVICE");
    }

    @Test
    @DisplayName("采集时间早于课次开始前 2h → 400，拒绝批量回填历史轨迹")
    void recordTooEarlyRejected() {
        assertThatThrownBy(() -> service.record(LESSON_NO, TEACHER,
                new TripPointService.PointCommand("DEPART", 39.9, 116.4, null, "DEVICE",
                        START.minusSeconds(2 * 3600 + 1))))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    @Test
    @DisplayName("采集时间晚于课次结束后 2h → 400")
    void recordTooLateRejected() {
        assertThatThrownBy(() -> service.record(LESSON_NO, TEACHER,
                new TripPointService.PointCommand("ARRIVE", 39.9, 116.4, null, "DEVICE",
                        END.plusSeconds(2 * 3600 + 1))))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    @Test
    @DisplayName("非本人课次上报 → 403")
    void recordRejectsOtherTeacher() {
        assertThatThrownBy(() -> service.record(LESSON_NO, 999L,
                new TripPointService.PointCommand("DEPART", 39.9, 116.4, null, "DEVICE", START)))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    @DisplayName("point_type 不在白名单 → 400")
    void recordRejectsUnknownType() {
        assertThatThrownBy(() -> service.record(LESSON_NO, TEACHER,
                new TripPointService.PointCommand("TELEPORT", 39.9, 116.4, null, "DEVICE", START)))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }

    @Test
    @DisplayName("家长读取非本课次行程 → 403")
    void guardianOfOtherLessonForbidden() {
        assertThatThrownBy(() -> service.statusForGuardian(LESSON_NO, 999L))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
    }

    @Test
    @DisplayName("坐标已被保留期清理的点不展示（视为尚未开始行程）")
    void purgedPointIsHidden() {
        when(tripSharePort.isEnabled(LESSON_NO)).thenReturn(true);
        when(repository.findLatestByLesson(LESSON_NO)).thenReturn(Optional.of(new TripPoint(
                1L, "TP1", LESSON_NO, "DEPART", null, null, null, "DEVICE", START, START)));

        TripPointService.TripStatus status = service.statusForGuardian(LESSON_NO, GUARDIAN);

        assertThat(status.tripShared()).isTrue();
        assertThat(status.lastPoint()).isNull();
        assertThat(status.updatedAt()).isNull();
    }
}
