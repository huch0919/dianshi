package com.dianshi.safety.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T075 验收：幂等键格式固定；连续两次 SOS 只产生一条有效求助记录与一次通知。
 * <p>
 * 以内存假存储模拟「查询生效记录 → 判定 → 落库/通知」流程，验证合并窗口语义。
 */
class SafetyIdempotencyTest {

    private static final Instant BASE = Instant.parse("2026-12-07T10:00:00Z");

    private final SafetyIdempotency idempotency = new SafetyIdempotency();

    @Test
    @DisplayName("幂等键固定为 {lessonNo}:checkin 与 {lessonNo}:sos")
    void keyFormats() {
        assertThat(idempotency.checkinKey("L001")).isEqualTo("L001:checkin");
        assertThat(idempotency.sosKey("L001")).isEqualTo("L001:sos");
    }

    @Test
    @DisplayName("连续两次 SOS（5 分钟内）只产生一条记录与一次通知")
    void duplicateSosWithinWindowMerged() {
        FakeSosStore store = new FakeSosStore();
        Notifier notifier = new Notifier();

        trigger(store, notifier, BASE);
        trigger(store, notifier, BASE.plus(Duration.ofMinutes(1)));

        assertThat(store.records).hasSize(1);
        assertThat(notifier.invocations).isEqualTo(1);
    }

    @Test
    @DisplayName("超过 5 分钟再次触发产生新的求助记录与新的通知")
    void sosAfterWindowCreatesNewRecord() {
        FakeSosStore store = new FakeSosStore();
        Notifier notifier = new Notifier();

        trigger(store, notifier, BASE);
        trigger(store, notifier, BASE.plus(Duration.ofMinutes(5)));
        trigger(store, notifier, BASE.plus(Duration.ofMinutes(11)));

        assertThat(store.records).hasSize(3);
        assertThat(notifier.invocations).isEqualTo(3);
    }

    @Test
    @DisplayName("合并窗口边界：恰好 5 分钟允许新记录，4 分 59 秒合并")
    void mergeWindowBoundary() {
        assertThat(idempotency.decide("SOS-1", BASE, BASE.plus(Duration.ofMinutes(5))))
                .isEqualTo(SafetyIdempotency.Decision.CREATE);
        assertThat(idempotency.decide("SOS-1", BASE, BASE.plusSeconds(299)))
                .isEqualTo(SafetyIdempotency.Decision.MERGE);
        assertThat(idempotency.decide(null, null, BASE))
                .isEqualTo(SafetyIdempotency.Decision.CREATE);
    }

    /** 模拟 SosService 的触发流程：查生效记录 → 判定 → 新建并通知。 */
    private void trigger(FakeSosStore store, Notifier notifier, Instant now) {
        String lessonNo = "L001";
        FakeSosStore.Record active = store.active(lessonNo);
        SafetyIdempotency.Decision decision = idempotency.decide(
                active == null ? null : active.sosNo(),
                active == null ? null : active.triggeredAt(),
                now);
        if (decision == SafetyIdempotency.Decision.MERGE) {
            return;
        }
        store.records.add(new FakeSosStore.Record("SOS-" + (store.records.size() + 1), lessonNo, now));
        notifier.invocations++;
    }

    private static final class FakeSosStore {
        private final List<Record> records = new ArrayList<>();

        Record active(String lessonNo) {
            return records.stream().filter(r -> r.lessonNo().equals(lessonNo))
                    .reduce((first, second) -> second).orElse(null);
        }

        record Record(String sosNo, String lessonNo, Instant triggeredAt) {
        }
    }

    private static final class Notifier {
        private int invocations;
    }
}
