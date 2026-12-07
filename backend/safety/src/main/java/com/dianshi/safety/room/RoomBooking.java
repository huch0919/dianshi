package com.dianshi.safety.room;

import java.time.Instant;

/**
 * 共享教室预约（表 {@code shared_room_booking}，T079）。
 *
 * @param id        主键
 * @param bookingNo 预约业务编号
 * @param roomId    教室 id
 * @param lessonNo  课次业务编号
 * @param startAt   预约开始时间
 * @param endAt     预约结束时间
 * @param status    状态 BOOKED/CANCELED
 */
public record RoomBooking(
        Long id,
        String bookingNo,
        long roomId,
        String lessonNo,
        Instant startAt,
        Instant endAt,
        Status status) {

    /** 预约状态（取消置 CANCELED，不物理删除）。 */
    public enum Status {
        BOOKED, CANCELED
    }

    /** 是否与给定时间窗重叠（半开区间 [start, end)）。 */
    public boolean overlaps(Instant start, Instant end) {
        return status == Status.BOOKED && startAt.isBefore(end) && endAt.isAfter(start);
    }
}
