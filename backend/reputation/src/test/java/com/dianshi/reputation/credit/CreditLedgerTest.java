package com.dianshi.reputation.credit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 积分事件溯源与快照测试（T070，验收：
 * 按 {@code occurred_at} 回放某日分值 = 库中当时快照值；快照次月 1 日生效）。
 */
class CreditLedgerTest {

    private CreditLedgerRepository repository;
    private CreditLedger ledger;

    private static final Instant BASE = Instant.parse("2026-06-15T00:00:00Z");

    @BeforeEach
    void setUp() {
        repository = mock(CreditLedgerRepository.class);
        ledger = new CreditLedger(repository);
    }

    @Test
    @DisplayName("按 occurred_at 回放：最近快照 + 其后事件 delta 之和")
    void replayFromLatestSnapshot() {
        Instant snapshotAt = BASE.minus(30, ChronoUnit.DAYS);
        when(repository.findLatestSnapshot(777L, BASE))
                .thenReturn(Optional.of(new CreditSnapshot(1L, 777L, snapshotAt, 600, 10, 2, "T1")));
        when(repository.findEventsByTeacher(eq(777L), eq(snapshotAt), eq(BASE)))
                .thenReturn(List.of(
                        new CreditEvent(10L, "CE1", 777L,
                                CreditEvent.CreditEventType.LESSON_DONE, "L001", 10, BASE.minus(10, ChronoUnit.DAYS)),
                        new CreditEvent(11L, "CE2", 777L,
                                CreditEvent.CreditEventType.REVIEW_BAD, "RV001", -5, BASE.minus(5, ChronoUnit.DAYS))));

        int score = ledger.replayScoreAt(777L, BASE);

        assertThat(score).isEqualTo(605); // 600 + 10 - 5
    }

    @Test
    @DisplayName("无快照无事件回放得 0 分")
    void replayWithNoHistoryReturnsZero() {
        when(repository.findLatestSnapshot(anyLong(), any())).thenReturn(Optional.empty());
        when(repository.findEventsByTeacher(anyLong(), any(), any())).thenReturn(List.of());

        assertThat(ledger.replayScoreAt(888L, BASE)).isZero();
    }

    @Test
    @DisplayName("分值不为负：回放结果下限 0")
    void replayFloorAtZero() {
        when(repository.findLatestSnapshot(999L, BASE))
                .thenReturn(Optional.of(new CreditSnapshot(2L, 999L, BASE.minus(1, ChronoUnit.DAYS), 3, 10, 2, "T1")));
        when(repository.findEventsByTeacher(eq(999L), any(), eq(BASE)))
                .thenReturn(List.of(new CreditEvent(12L, "CE3", 999L,
                        CreditEvent.CreditEventType.NO_SHOW, "L009", -10, BASE)));

        assertThat(ledger.replayScoreAt(999L, BASE)).isZero();
    }

    @Test
    @DisplayName("快照周期生成：snapshot_at 取次月 1 日 00:00:00Z（档位次月生效）")
    void snapshotScheduledNextMonthStart() {
        when(repository.findLatestSnapshot(eq(777L), any())).thenReturn(Optional.empty());
        when(repository.findEventsByTeacher(eq(777L), any(), any())).thenReturn(List.of());
        when(repository.saveSnapshot(any())).thenAnswer(inv -> inv.getArgument(0));

        CreditSnapshot snapshot = ledger.generateSnapshot(777L, BASE);

        Instant expected = ZonedDateTime.ofInstant(BASE, ZoneOffset.UTC)
                .plusMonths(1)
                .withDayOfMonth(1)
                .truncatedTo(ChronoUnit.DAYS)
                .toInstant();
        assertThat(snapshot.snapshotAt()).isEqualTo(expected); // 2026-07-01T00:00:00Z
        assertThat(snapshot.score()).isZero();
        assertThat(snapshot.feeTier()).isEqualTo("T1");
    }

    @Test
    @DisplayName("CreditReplayJob.nextSnapshotAt 与 CreditLedger 口径一致")
    void jobSnapshotAtConsistent() {
        Instant expected = ZonedDateTime.of(2026, 7, 1, 0, 0, 0, 0, ZoneOffset.UTC).toInstant();
        assertThat(CreditReplayJob.nextSnapshotAt(BASE)).isEqualTo(expected);
    }

    @Test
    @DisplayName("append 生成 eventNo 且透传事件字段")
    void appendGeneratesEventNo() {
        when(repository.appendEvent(any())).thenAnswer(inv -> inv.getArgument(0));

        CreditEvent event = ledger.append(777L, CreditEvent.CreditEventType.LESSON_DONE,
                "L100", 10, BASE);

        assertThat(event.eventNo()).startsWith("CE");
        assertThat(event.teacherId()).isEqualTo(777L);
        assertThat(event.eventType()).isEqualTo(CreditEvent.CreditEventType.LESSON_DONE);
        assertThat(event.sourceNo()).isEqualTo("L100");
        assertThat(event.delta()).isEqualTo(10);
        assertThat(event.occurredAt()).isEqualTo(BASE);
    }
}
