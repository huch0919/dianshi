package com.dianshi.safety.trip;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 002 移动端 T064：行程共享开关端点用例（对齐 Web 端 setTripShare 约定）。
 */
class TripShareServiceTest {

    private static final String LESSON_NO = "L003";
    private static final long TEACHER = 10L;
    private static final Instant START = Instant.parse("2026-12-10T10:00:00Z");
    private static final Instant END = Instant.parse("2026-12-10T12:00:00Z");

    private final LessonAccessPort accessPort = lessonNo -> Optional.of(
            new LessonAccessPort.LessonAccess(TEACHER, 20L, START, END));

    @Test
    @DisplayName("教师开启共享 → 写开关，TTL = 课次结束 + 2h − 当前时间")
    void toggleOnComputesTtlFromLessonEnd() {
        RecordingPort port = new RecordingPort();
        TripShareService service = new TripShareService(port, accessPort);
        Instant now = START.plusSeconds(600);

        TripShareService.ShareResult result = service.toggle(LESSON_NO, TEACHER, true, now);

        assertThat(result.tripShared()).isTrue();
        assertThat(port.lastTtl).isEqualTo(Duration.between(now, END.plus(Duration.ofHours(2))));
    }

    @Test
    @DisplayName("课次已结束超 2h → TTL 取 2h 兜底，避免开关先于查看失效")
    void toggleAfterLessonUsesFallbackTtl() {
        RecordingPort port = new RecordingPort();
        TripShareService service = new TripShareService(port, accessPort);

        service.toggle(LESSON_NO, TEACHER, true, END.plus(Duration.ofHours(3)));

        assertThat(port.lastTtl).isEqualTo(Duration.ofHours(2));
    }

    @Test
    @DisplayName("非本人课次开关 → 403")
    void toggleRejectsOtherTeacher() {
        RecordingPort port = new RecordingPort();
        TripShareService service = new TripShareService(port, accessPort);

        assertThatThrownBy(() -> service.toggle(LESSON_NO, 999L, true))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(port.lastTtl).isNull();
    }

    @Test
    @DisplayName("关闭共享：写关闭标记（Redis 实现即删除键）")
    void toggleOff() {
        RecordingPort port = new RecordingPort();
        TripShareService service = new TripShareService(port, accessPort);

        TripShareService.ShareResult result = service.toggle(LESSON_NO, TEACHER, false);

        assertThat(result.tripShared()).isFalse();
        assertThat(port.lastEnabled).isFalse();
    }

    /** 记录写入参数的端口桩。 */
    private static final class RecordingPort implements TripSharePort {
        private Boolean lastEnabled;
        private Duration lastTtl;
        private boolean enabled;

        @Override
        public boolean isEnabled(String lessonNo) {
            return enabled;
        }

        @Override
        public void setEnabled(String lessonNo, boolean enabled, Duration ttl) {
            this.lastEnabled = enabled;
            this.lastTtl = ttl;
            this.enabled = enabled;
        }
    }
}
