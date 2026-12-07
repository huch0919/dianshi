package com.dianshi.safety.room;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;

/**
 * 共享教室预约（T079，FR-032）：同时段二次预约返回 409，并给出最近可用时段。
 * <ul>
 *   <li>冲突判定：同教室 {@code status=BOOKED} 且时间窗重叠（半开区间）；</li>
 *   <li>并发兜底：{@code uk_room_slot (room_id, start_at)} 冲突同样转为 409；</li>
 *   <li>{@link #nearestAvailableSlot} 从期望开始时间向后扫描已预约，返回第一个容纳所需时长的空档。</li>
 * </ul>
 */
@Service
public class RoomBookingService {

    private static final DateTimeFormatter SLOT_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneOffset.UTC);

    private final RoomBookingRepository repository;

    public RoomBookingService(RoomBookingRepository repository) {
        this.repository = repository;
    }

    /**
     * 预约教室。
     *
     * @param roomId   教室 id
     * @param lessonNo 课次业务编号
     * @param startAt  开始时间
     * @param endAt    结束时间
     * @return 已落库预约
     * @throws BusinessException 409 同时段已预约（message 含最近可用时段）
     */
    public RoomBooking book(long roomId, String lessonNo, Instant startAt, Instant endAt) {
        if (roomId <= 0 || lessonNo == null || lessonNo.isBlank()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少教室或课次信息");
        }
        if (startAt == null || endAt == null || !startAt.isBefore(endAt)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "预约时间窗非法");
        }
        List<RoomBooking> conflicts = repository.findOverlapping(roomId, startAt, endAt);
        if (!conflicts.isEmpty()) {
            throw conflict(roomId, startAt, endAt, conflicts.get(0));
        }
        RoomBooking booking = new RoomBooking(null, nextBookingNo(), roomId, lessonNo,
                startAt, endAt, RoomBooking.Status.BOOKED);
        try {
            return repository.save(booking);
        } catch (DuplicateKeyException duplicate) {
            // uk_room_slot 并发兜底：同教室同开始时刻只允许一条
            throw conflict(roomId, startAt, endAt, null);
        }
    }

    /**
     * 最近可用时段：从 {@code desiredStart} 起向后找第一个可容纳 {@code duration} 的空档。
     *
     * @return 无可容纳空档时返回 empty（如全部时段已排满）
     */
    public Optional<Slot> nearestAvailableSlot(long roomId, Instant desiredStart, Duration duration) {
        Instant cursor = desiredStart;
        for (RoomBooking booked : repository.findBookedFrom(roomId, desiredStart)) {
            if (!booked.startAt().isBefore(cursor.plus(duration))) {
                return Optional.of(new Slot(cursor, cursor.plus(duration)));
            }
            if (booked.endAt().isAfter(cursor)) {
                cursor = booked.endAt();
            }
        }
        return Optional.of(new Slot(cursor, cursor.plus(duration)));
    }

    private BusinessException conflict(long roomId, Instant startAt, Instant endAt, RoomBooking conflict) {
        Duration duration = Duration.between(startAt, endAt);
        String suggestion = nearestAvailableSlot(roomId, startAt, duration)
                .map(slot -> "最近可用时段：" + SLOT_FORMAT.format(slot.startAt())
                        + "–" + SLOT_FORMAT.format(slot.endAt()))
                .orElse("暂无可容纳该时长的空档");
        return new BusinessException(ErrorCode.CONFLICT,
                "同时段教室已被预约（" + (conflict == null ? "并发占用" : conflict.bookingNo()) + "），" + suggestion);
    }

    private static String nextBookingNo() {
        return "RB" + DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)
                .format(Instant.now()) + ThreadLocalRandom.current().nextInt(1000, 9999);
    }

    /** 可用时段（半开区间 [startAt, endAt)）。 */
    public record Slot(Instant startAt, Instant endAt) {
    }
}
