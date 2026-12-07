package com.dianshi.safety.room;

import java.time.Instant;
import java.util.List;

/**
 * 共享教室预约仓储（T079，表 {@code shared_room_booking}）。
 */
public interface RoomBookingRepository {

    /** 落库（uk_booking_no / uk_room_slot 冲突抛 DuplicateKeyException）。 */
    RoomBooking save(RoomBooking booking);

    /** 指定教室在时间窗内仍生效的预约（start_at &lt; end AND end_at &gt; start AND status='BOOKED'）。 */
    List<RoomBooking> findOverlapping(long roomId, Instant start, Instant end);

    /** 该教室从 {@code from} 起的生效预约（按开始时间升序，供最近可用时段计算）。 */
    List<RoomBooking> findBookedFrom(long roomId, Instant from);
}
