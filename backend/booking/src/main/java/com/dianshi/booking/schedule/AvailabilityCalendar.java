package com.dianshi.booking.schedule;

import java.time.Instant;
import java.util.List;

import com.dianshi.booking.domain.TrialLesson;
import com.dianshi.booking.domain.TrialLessonRepository;
import org.springframework.stereotype.Component;

/**
 * 排课日历（T046）：教师档期与学生时段双向冲突校验。
 * <p>
 * 占用判定 = 对方仍处 BOOKED/STARTED 状态且时间窗重叠
 * （existing.scheduled_start &lt; new.end AND existing.scheduled_end &gt; new.start），
 * 由仓储在 SQL 层过滤；本类只负责把「教师占用 / 学生占用」翻译为带 reason 的冲突结论。
 */
@Component
public class AvailabilityCalendar {

    /** 冲突检查结论：available=false 时 reason 描述冲突方与占用的既有试课编号。 */
    public record ConflictCheck(boolean available, String reason) {
    }

    private final TrialLessonRepository trialLessonRepository;

    public AvailabilityCalendar(TrialLessonRepository trialLessonRepository) {
        this.trialLessonRepository = trialLessonRepository;
    }

    /** 双向校验：先查教师档期，再查学生自身其他预约；均空闲返回 available=true。 */
    public ConflictCheck check(long teacherId, long studentId, Instant start, Instant end) {
        List<TrialLesson> teacherBusy = trialLessonRepository.listByTeacherAndTimeRange(teacherId, start, end);
        if (!teacherBusy.isEmpty()) {
            return new ConflictCheck(false,
                    "教师在该时段已有试课预约：" + teacherBusy.get(0).trialNo());
        }
        List<TrialLesson> studentBusy = trialLessonRepository.listByStudentAndTimeRange(studentId, start, end);
        if (!studentBusy.isEmpty()) {
            return new ConflictCheck(false,
                    "学生在该时段已有其他预约：" + studentBusy.get(0).trialNo());
        }
        return new ConflictCheck(true, null);
    }
}
