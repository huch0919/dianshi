package com.dianshi.safety.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;

/**
 * T079 验收：同时段二次预约返回 409 并给出最近可用时段。
 */
class RoomBookingServiceTest {

    private static final long ROOM_ID = 11L;
    private static final Instant BASE = Instant.parse("2026-12-10T10:00:00Z");

    private InMemoryRoomBookingRepository repository;
    private RoomBookingService service;

    @BeforeEach
    void setUp() {
        repository = new InMemoryRoomBookingRepository();
        service = new RoomBookingService(repository);
    }

    @Test
    @DisplayName("首次预约成功，同时段二次预约返回 409 并给出最近可用时段")
    void overlappingBookingRejectedWithSuggestion() {
        service.book(ROOM_ID, "L001", BASE, BASE.plus(Duration.ofHours(1)));

        assertThatThrownBy(() -> service.book(ROOM_ID, "L002", BASE, BASE.plus(Duration.ofHours(1))))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(e.getMessage()).contains("最近可用时段：2026-12-10 11:00–2026-12-10 12:00");
                });
    }

    @Test
    @DisplayName("部分重叠（前一节结束时刻相接）也判定冲突")
    void touchingIntervalIsNotConflictButOverlapIs() {
        service.book(ROOM_ID, "L001", BASE, BASE.plus(Duration.ofHours(1)));

        // 相接（11:00 开始）不冲突
        RoomBooking next = service.book(ROOM_ID, "L002",
                BASE.plus(Duration.ofHours(1)), BASE.plus(Duration.ofHours(2)));
        assertThat(next.status()).isEqualTo(RoomBooking.Status.BOOKED);

        // 与第二节重叠 → 409
        assertThatThrownBy(() -> service.book(ROOM_ID, "L003",
                BASE.plus(Duration.ofMinutes(90)), BASE.plus(Duration.ofHours(2))))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("最近可用时段跳过连续占用区间")
    void nearestSlotSkipsBookedIntervals() {
        service.book(ROOM_ID, "L001", BASE, BASE.plus(Duration.ofHours(1)));
        service.book(ROOM_ID, "L002", BASE.plus(Duration.ofHours(1)), BASE.plus(Duration.ofHours(2)));

        RoomBookingService.Slot slot = service.nearestAvailableSlot(
                ROOM_ID, BASE, Duration.ofMinutes(45)).orElseThrow();

        assertThat(slot.startAt()).isEqualTo(BASE.plus(Duration.ofHours(2)));
        assertThat(slot.endAt()).isEqualTo(BASE.plus(Duration.ofHours(2)).plus(Duration.ofMinutes(45)));
    }

    @Test
    @DisplayName("uk_room_slot 并发冲突同样转为 409")
    void duplicateKeyConvertedToConflict() {
        RoomBookingRepository failing = mock(RoomBookingRepository.class);
        when(failing.findOverlapping(any(Long.class), any(), any())).thenReturn(List.of());
        when(failing.save(any())).thenThrow(new DuplicateKeyException("uk_room_slot"));
        RoomBookingService failingService = new RoomBookingService(failing);

        assertThatThrownBy(() -> failingService.book(ROOM_ID, "L001", BASE, BASE.plus(Duration.ofHours(1))))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).errorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    /** 内存预约仓储（测试不依赖数据库）。 */
    private static final class InMemoryRoomBookingRepository implements RoomBookingRepository {
        private final List<RoomBooking> rows = new ArrayList<>();
        private long sequence;

        @Override
        public RoomBooking save(RoomBooking booking) {
            RoomBooking stored = new RoomBooking(++sequence, booking.bookingNo(), booking.roomId(),
                    booking.lessonNo(), booking.startAt(), booking.endAt(), booking.status());
            rows.add(stored);
            return stored;
        }

        @Override
        public List<RoomBooking> findOverlapping(long roomId, Instant start, Instant end) {
            return rows.stream()
                    .filter(r -> r.roomId() == roomId && r.overlaps(start, end))
                    .sorted(Comparator.comparing(RoomBooking::startAt))
                    .toList();
        }

        @Override
        public List<RoomBooking> findBookedFrom(long roomId, Instant from) {
            return rows.stream()
                    .filter(r -> r.roomId() == roomId && r.status() == RoomBooking.Status.BOOKED)
                    .filter(r -> r.endAt().isAfter(from))
                    .sorted(Comparator.comparing(RoomBooking::startAt))
                    .toList();
        }
    }
}
