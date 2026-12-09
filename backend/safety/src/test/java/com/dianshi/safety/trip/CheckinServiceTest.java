package com.dianshi.safety.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.safety.domain.SafetyEvent;

/**
 * T080 验收：首访未开启行程共享则打卡被拒；打卡记录含时间与坐标。
 * 附加：超出授课半径打卡被拒（契约 409）。
 */
class CheckinServiceTest {

    private static final String LESSON_NO = "L001";
    private static final Instant NOW = Instant.parse("2026-12-10T18:00:00Z");
    private static final double TEACHER_LAT = 39.9042;
    private static final double TEACHER_LON = 116.4074;
    private static final long TEACHER_ACCOUNT_ID = 100L;
    private static final long GUARDIAN_ACCOUNT_ID = 200L;

    private InMemorySafetyEventRepository repository;
    private boolean tripSharingEnabled;
    private CheckinService service;

    @BeforeEach
    void setUp() {
        repository = new InMemorySafetyEventRepository();
        tripSharingEnabled = false;
        TripSharePort tripSharePort = lessonNo -> tripSharingEnabled;
        TeacherLocationPort locationPort = lessonNo -> Optional.of(
                new TeacherLocationPort.TeacherLocation(TEACHER_LAT, TEACHER_LON, 1000));
        LessonAccessPort lessonAccessPort = lessonNo -> Optional.of(new LessonAccessPort.LessonAccess(
                TEACHER_ACCOUNT_ID, GUARDIAN_ACCOUNT_ID, NOW.minusSeconds(3600), NOW.plusSeconds(3600)));
        service = new CheckinService(tripSharePort, locationPort, repository, lessonAccessPort);
    }

    @Test
    @DisplayName("首访未开启行程共享 → 打卡被拒（409），不落记录")
    void firstVisitWithoutTripShareRejected() {
        assertThatThrownBy(() -> service.checkin(LESSON_NO, TEACHER_LAT, TEACHER_LON, true, NOW))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(e.getMessage()).contains("行程共享");
                });
        assertThat(repository.events).isEmpty();
    }

    @Test
    @DisplayName("首访已开启行程共享且半径内 → 打卡成功，记录含时间与坐标")
    void firstVisitWithinRadiusRecorded() {
        tripSharingEnabled = true;

        CheckinResult result = service.checkin(LESSON_NO, TEACHER_LAT, TEACHER_LON, true, NOW);

        assertThat(result.checkinAt()).isEqualTo(NOW);
        assertThat(result.withinRadius()).isTrue();
        assertThat(result.distanceMeters()).isZero();
        assertThat(repository.events).hasSize(1);
        SafetyEvent saved = repository.events.get(0);
        assertThat(saved.eventType()).isEqualTo(SafetyEvent.EventType.CHECKIN);
        assertThat(saved.triggeredAt()).isEqualTo(NOW);
        assertThat(saved.latitude()).isEqualTo(TEACHER_LAT);
        assertThat(saved.longitude()).isEqualTo(TEACHER_LON);
    }

    @Test
    @DisplayName("非首访未开启行程共享也可打卡（仅首访强制）")
    void nonFirstVisitWithoutTripShareAllowed() {
        CheckinResult result = service.checkin(LESSON_NO, TEACHER_LAT, TEACHER_LON, false, NOW);

        assertThat(result.withinRadius()).isTrue();
        assertThat(repository.events).hasSize(1);
    }

    @Test
    @DisplayName("超出授课半径 → 打卡被拒（409），不落记录")
    void outsideRadiusRejected() {
        // 纬度偏移 0.02° ≈ 2.2km > 1000m
        assertThatThrownBy(() -> service.checkin(LESSON_NO, TEACHER_LAT + 0.02, TEACHER_LON, false, NOW))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(e.getMessage()).contains("超出授课半径");
                });
        assertThat(repository.events).isEmpty();
    }

    @Test
    @DisplayName("手动确认到课（无定位来源）→ 落 CHECKIN 且坐标为 null、摘要标明手动")
    void manualCheckInRecordsWithoutCoordinates() {
        ManualCheckinResult result = service.manualCheckIn(LESSON_NO, TEACHER_ACCOUNT_ID);

        assertThat(result.source()).isEqualTo("MANUAL_CONFIRM");
        assertThat(result.located()).isFalse();
        assertThat(result.checkinNo()).startsWith("CK");
        assertThat(repository.events).hasSize(1);
        SafetyEvent saved = repository.events.get(0);
        assertThat(saved.eventType()).isEqualTo(SafetyEvent.EventType.CHECKIN);
        assertThat(saved.coordinatesPurged()).isTrue();
        assertThat(saved.summary()).contains("手动确认到课（无定位来源）");
    }

    @Test
    @DisplayName("手动确认到课：非本人课次 403，不落记录")
    void manualCheckInRejectsOtherTeacher() {
        assertThatThrownBy(() -> service.manualCheckIn(LESSON_NO, 999L))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(repository.events).isEmpty();
    }

    /** 内存安全事件仓储（测试不依赖数据库）。 */
    private static final class InMemorySafetyEventRepository implements
            com.dianshi.safety.domain.SafetyEventRepository {
        private final List<SafetyEvent> events = new ArrayList<>();

        @Override
        public SafetyEvent save(SafetyEvent event) {
            events.add(event);
            return event;
        }

        @Override
        public Optional<SafetyEvent> findBySosNo(String sosNo) {
            return events.stream().filter(e -> e.sosNo().equals(sosNo)).findFirst();
        }

        @Override
        public Optional<SafetyEvent> findLatestByLesson(String lessonNo, SafetyEvent.EventType eventType) {
            return events.stream()
                    .filter(e -> e.lessonNo().equals(lessonNo) && e.eventType() == eventType)
                    .reduce((first, second) -> second);
        }

        @Override
        public List<SafetyEvent> findAll() {
            return List.copyOf(events);
        }

        @Override
        public int purgeCoordinatesBefore(Instant cutoff) {
            return 0;
        }
    }
}
