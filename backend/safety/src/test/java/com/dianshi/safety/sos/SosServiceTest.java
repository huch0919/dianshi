package com.dianshi.safety.sos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.dianshi.common.audit.AuditLogWriter;
import com.dianshi.safety.app.SafetyIdempotency;
import com.dianshi.safety.audit.SafetyAuditListener;
import com.dianshi.safety.domain.SafetyEvent;
import com.dianshi.safety.domain.SafetyEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * T081 验收：触发后 10 秒内家长端与运营端均收到通知；记录含 {@code triggeredAt} 与坐标。
 * 附加：5 分钟内重复触发只产生一条记录与一次通知。
 */
class SosServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T18:05:00Z");

    private InMemorySafetyEventRepository repository;
    private CountingNotifier notifier;
    private AuditLogWriter auditLogWriter;
    private SosService service;

    @BeforeEach
    void setUp() {
        repository = new InMemorySafetyEventRepository();
        notifier = new CountingNotifier();
        auditLogWriter = mock(AuditLogWriter.class);
        SafetyAuditListener auditListener = new SafetyAuditListener(auditLogWriter, new ObjectMapper());
        service = new SosService(new SafetyIdempotency(), repository, auditListener, notifier);
    }

    @Test
    @DisplayName("触发后 10 秒内家长端与运营端均收到通知，记录含时间与坐标")
    void triggerNotifiesBothChannelsWithinTenSeconds() {
        long startedAt = System.nanoTime();
        SosRecord record = service.trigger("L001", 39.9042, 116.4074, NOW);
        long elapsedMillis = Duration.ofNanos(System.nanoTime() - startedAt).toMillis();

        assertThat(record.notifiedGuardian()).isTrue();
        assertThat(record.notifiedOps()).isTrue();
        assertThat(record.triggeredAt()).isEqualTo(NOW);
        assertThat(elapsedMillis).as("双通道通知必须在 10 秒内完成").isLessThan(10_000);

        assertThat(repository.events).hasSize(1);
        SafetyEvent saved = repository.events.get(0);
        assertThat(saved.triggeredAt()).isEqualTo(NOW);
        assertThat(saved.latitude()).isEqualTo(39.9042);
        assertThat(saved.longitude()).isEqualTo(116.4074);
        assertThat(saved.status()).isEqualTo(SafetyEvent.Status.NOTIFIED);
        verify(auditLogWriter, times(1))
                .append(any(), anyString(), anyString(), anyString(), any(), anyString(), any());
    }

    @Test
    @DisplayName("5 分钟内重复触发合并：同一单号、一条记录、一次通知")
    void duplicateWithinWindowMerged() {
        SosRecord first = service.trigger("L001", 39.9042, 116.4074, NOW);
        SosRecord second = service.trigger("L001", 39.9042, 116.4074, NOW.plus(Duration.ofMinutes(2)));

        assertThat(second.sosNo()).isEqualTo(first.sosNo());
        assertThat(repository.events).hasSize(1);
        assertThat(notifier.invocations).isEqualTo(1);
    }

    @Test
    @DisplayName("超过 5 分钟再次触发产生新记录与第二次通知")
    void triggerAfterWindowCreatesNewRecord() {
        service.trigger("L001", 39.9042, 116.4074, NOW);
        service.trigger("L001", 39.9042, 116.4074, NOW.plus(Duration.ofMinutes(6)));

        assertThat(repository.events).hasSize(2);
        assertThat(notifier.invocations).isEqualTo(2);
    }

    private static final class CountingNotifier implements SosNotifier {
        private int invocations;

        @Override
        public Notification notify(String sosNo, String lessonNo, Instant triggeredAt,
                                   Double latitude, Double longitude) {
            invocations++;
            return new Notification(true, true);
        }
    }

    /** 内存安全事件仓储（测试不依赖数据库）。 */
    private static final class InMemorySafetyEventRepository implements SafetyEventRepository {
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
