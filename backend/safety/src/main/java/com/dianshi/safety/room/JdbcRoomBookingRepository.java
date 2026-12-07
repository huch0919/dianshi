package com.dianshi.safety.room;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

/**
 * 共享教室预约 JDBC 仓储（T079）。
 */
@Repository
public class JdbcRoomBookingRepository implements RoomBookingRepository {

    private static final String INSERT_SQL = """
            INSERT INTO shared_room_booking (booking_no, room_id, lesson_no, start_at, end_at, status)
            VALUES (?, ?, ?, ?, ?, ?)
            """;
    private static final String SELECT_COLUMNS = """
            SELECT id, booking_no, room_id, lesson_no, start_at, end_at, status
            FROM shared_room_booking
            """;
    private static final String SELECT_OVERLAPPING_SQL = SELECT_COLUMNS + """
            WHERE room_id = ? AND status = 'BOOKED' AND start_at < ? AND end_at > ?
            ORDER BY start_at
            """;
    private static final String SELECT_FROM_SQL = SELECT_COLUMNS + """
            WHERE room_id = ? AND status = 'BOOKED' AND end_at > ?
            ORDER BY start_at
            """;

    private static final RowMapper<RoomBooking> MAPPER = (rs, rowNum) -> new RoomBooking(
            rs.getLong("id"),
            rs.getString("booking_no"),
            rs.getLong("room_id"),
            rs.getString("lesson_no"),
            toInstant(rs.getTimestamp("start_at")),
            toInstant(rs.getTimestamp("end_at")),
            RoomBooking.Status.valueOf(rs.getString("status")));

    private final JdbcTemplate jdbcTemplate;

    public JdbcRoomBookingRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public RoomBooking save(RoomBooking booking) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, booking.bookingNo());
            ps.setLong(2, booking.roomId());
            ps.setString(3, booking.lessonNo());
            ps.setTimestamp(4, Timestamp.from(booking.startAt()));
            ps.setTimestamp(5, Timestamp.from(booking.endAt()));
            ps.setString(6, booking.status().name());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return new RoomBooking(key == null ? booking.id() : key.longValue(), booking.bookingNo(),
                booking.roomId(), booking.lessonNo(), booking.startAt(), booking.endAt(), booking.status());
    }

    @Override
    public List<RoomBooking> findOverlapping(long roomId, Instant start, Instant end) {
        return jdbcTemplate.query(SELECT_OVERLAPPING_SQL, MAPPER,
                roomId, Timestamp.from(end), Timestamp.from(start));
    }

    @Override
    public List<RoomBooking> findBookedFrom(long roomId, Instant from) {
        return jdbcTemplate.query(SELECT_FROM_SQL, MAPPER, roomId, Timestamp.from(from));
    }

    private static Instant toInstant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
