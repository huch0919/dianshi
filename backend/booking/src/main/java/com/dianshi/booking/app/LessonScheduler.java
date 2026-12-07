package com.dianshi.booking.app;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import com.dianshi.booking.domain.Lesson;
import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.Order;
import com.dianshi.booking.domain.OrderRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.demand.demand.DemandProfile;
import com.dianshi.demand.demand.DemandProfileRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * IN_ESCROW 自动排课（T054 booking 半）：托管入账推进成功后，按订单快照
 * package_lessons 一次性生成 seq 1..N 课次（status=SCHEDULED）。
 * <ul>
 *   <li>幂等：先查已有课次（listByOrderNo），非空即跳过——重复 ESCROW 事件不重复建课；</li>
 *   <li>时段：订单表无 demand 关联列，按 student_id 反查学生当前有效需求
 *       （DemandProfileRepository.findActiveByStudentId），取 timeSlots 第一个时段
 *       （dayOfWeek/startTime/endTime，startTime/endTime 缺省 18:00–19:00）；</li>
 *   <li>排期：首课取「下一周同日」（当周该日已过或当天即顺延一周），后续课次周维度顺延
 *       （每节 +7 天），统一 UTC；</li>
 *   <li>confirm_deadline 初始 = scheduled_end + 48h（完课时按 finished_at 重算，T056）。</li>
 * </ul>
 */
@Component
public class LessonScheduler {

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final LocalTime DEFAULT_START = LocalTime.of(18, 0);
    private static final LocalTime DEFAULT_END = LocalTime.of(19, 0);

    private final OrderRepository orderRepository;
    private final DemandProfileRepository demandRepository;
    private final LessonRepository lessonRepository;
    private final long confirmDeadlineHours;

    public LessonScheduler(OrderRepository orderRepository,
                           DemandProfileRepository demandRepository,
                           LessonRepository lessonRepository,
                           @Value("${dianshi.lesson.confirm-deadline-hours:48}") long confirmDeadlineHours) {
        this.orderRepository = orderRepository;
        this.demandRepository = demandRepository;
        this.lessonRepository = lessonRepository;
        this.confirmDeadlineHours = confirmDeadlineHours;
    }

    /** 托管入账后自动排课入口（markEscrowDeposited 调用）。 */
    public int scheduleForOrder(String orderNo) {
        return scheduleForOrder(orderNo, Instant.now());
    }

    /**
     * 为订单排课，返回本次新建课次数；已有课次（重复事件）返回 0 且零写入。
     * now 参数供测试注入时钟。
     */
    int scheduleForOrder(String orderNo, Instant now) {
        Order order = orderRepository.findByOrderNo(orderNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "订单不存在：" + orderNo));
        if (!lessonRepository.listByOrderNo(orderNo).isEmpty()) {
            return 0;
        }
        DemandProfile demand = demandRepository.findActiveByStudentId(order.studentId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND,
                        "学生有效需求不存在：studentId=" + order.studentId()));
        if (demand.timeSlots() == null || demand.timeSlots().isEmpty()) {
            throw new BusinessException(ErrorCode.CONFLICT, "需求缺少可授课时段，无法自动排课：" + demand.demandNo());
        }
        Map<String, Object> slot = demand.timeSlots().get(0);
        int dayOfWeek = requireDayOfWeek(slot);
        LocalTime start = parseTime(slot.get("startTime"), DEFAULT_START);
        LocalTime end = parseTime(slot.get("endTime"), DEFAULT_END);
        LocalDate firstDate = nextWeekdayDate(now, dayOfWeek);
        for (int seq = 1; seq <= order.packageLessons(); seq++) {
            LocalDate lessonDate = firstDate.plusWeeks(seq - 1L);
            Instant scheduledStart = LocalDateTime.of(lessonDate, start).toInstant(ZoneOffset.UTC);
            Instant scheduledEnd = LocalDateTime.of(lessonDate, end).toInstant(ZoneOffset.UTC);
            lessonRepository.insert(new Lesson(null, nextLessonNo(now), orderNo, seq,
                    order.teacherId(), order.studentId(), null, scheduledStart, scheduledEnd,
                    modeOf(demand), null, scheduledEnd.plusSeconds(confirmDeadlineHours * 3600L),
                    null, LessonStates.SCHEDULED, null, null, null, null));
        }
        return order.packageLessons();
    }

    // ---------------------------------------------------------------- helpers

    /** demand.mode 允许 EITHER（契约 Lesson.mode 仅 ONLINE/OFFLINE），排课落库时归一为 ONLINE。 */
    private static String modeOf(DemandProfile demand) {
        return "OFFLINE".equals(demand.mode()) ? "OFFLINE" : "ONLINE";
    }

    private static int requireDayOfWeek(Map<String, Object> slot) {
        Object value = slot.get("dayOfWeek");
        if (!(value instanceof Number number)) {
            throw new BusinessException(ErrorCode.CONFLICT, "需求时段缺少 dayOfWeek，无法自动排课");
        }
        return number.intValue();
    }

    private static LocalTime parseTime(Object value, LocalTime fallback) {
        return value == null ? fallback : LocalTime.parse(String.valueOf(value), DateTimeFormatter.ISO_LOCAL_TIME);
    }

    /** 下一周同日：当周该日已过或当天即顺延一周（周维度排期，统一 UTC）。 */
    private static LocalDate nextWeekdayDate(Instant now, int dayOfWeek) {
        LocalDate today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        int daysAhead = (dayOfWeek - today.getDayOfWeek().getValue() + 7) % 7;
        if (daysAhead == 0) {
            daysAhead = 7;
        }
        return today.plusDays(daysAhead);
    }

    /** lessonNo = "L" + UTC 时间戳 + 6 位随机段。 */
    private static String nextLessonNo(Instant now) {
        return "L" + STAMP.format(now) + String.format("%06d", RANDOM.nextInt(1_000_000));
    }
}
