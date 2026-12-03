package com.dianshi.booking.app;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.dianshi.booking.domain.Lesson;
import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.statemachine.LessonStates;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import com.dianshi.demand.student.StudentProfile;
import com.dianshi.demand.student.StudentProfileRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 完课应用服务（T056，契约 POST /v1/teacher/lessons/{lessonNo}/finish，202；TEACHER 角色由
 * AuthInterceptor 按 /v1/teacher/ 前缀保证）。
 * <ul>
 *   <li>归属校验：AuditContext 账号经 TeacherRepository.findByAccountId 定位教师，课次
 *       teacher_id 必须与其一致（否则 FORBIDDEN「课次不属于当前教师」）；</li>
 *   <li>状态推进：仅 SCHEDULED/STARTED 可完课，经 FINISHED 连续推进到 PENDING_CONFIRM
 *       （{@link LessonStates} 白名单守卫 + 条件推进，0 行即并发冲突 CONFLICT）；</li>
 *   <li>confirm_deadline = finished_at + 48h（dianshi.lesson.confirm-deadline-hours，默认 48），
 *       超时未确认由 ConfirmTimeoutJob 转 PENDING_ARBITRATION（T059）；</li>
 *   <li>未成年人保护（T063 教师端列表同源）：学生仅返回昵称——不落、不返回真实姓名/学校/精确地址，
 *       maskedFields 恒为空列表（敏感字段在视图构造期即不出现）。</li>
 * </ul>
 */
@Service
public class LessonFinishService {

    private final LessonRepository lessonRepository;
    private final StudentProfileRepository studentRepository;
    private final TeacherRepository teacherRepository;
    private final long confirmDeadlineHours;

    public LessonFinishService(LessonRepository lessonRepository,
                               StudentProfileRepository studentRepository,
                               TeacherRepository teacherRepository,
                               @Value("${dianshi.lesson.confirm-deadline-hours:48}") long confirmDeadlineHours) {
        this.lessonRepository = lessonRepository;
        this.studentRepository = studentRepository;
        this.teacherRepository = teacherRepository;
        this.confirmDeadlineHours = confirmDeadlineHours;
    }

    /** 提交完课：SCHEDULED/STARTED → FINISHED → PENDING_CONFIRM，返回最新课次视图。 */
    public TeacherLessonView finish(String lessonNo, long accountId) {
        long teacherId = requireTeacherId(accountId);
        Lesson lesson = lessonRepository.findByLessonNo(lessonNo)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "课次不存在：" + lessonNo));
        if (lesson.teacherId() != teacherId) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "课次不属于当前教师");
        }
        LessonStates status = lesson.status();
        if (status != LessonStates.SCHEDULED && status != LessonStates.STARTED) {
            throw new BusinessException(ErrorCode.CONFLICT, "课次状态不可完课：" + status);
        }
        LessonStates.assertTransition(status, LessonStates.FINISHED);
        if (lessonRepository.updateStatus(lessonNo, status, LessonStates.FINISHED) == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "课次状态已被并发处理：" + lessonNo);
        }
        Instant finishedAt = Instant.now();
        Instant confirmDeadline = finishedAt.plus(Duration.ofHours(confirmDeadlineHours));
        if (lessonRepository.markFinished(lessonNo, finishedAt, confirmDeadline) == 0) {
            throw new BusinessException(ErrorCode.CONFLICT, "课次状态已被并发处理：" + lessonNo);
        }
        return viewOf(lessonRepository.findByLessonNo(lessonNo).orElseThrow());
    }

    /** 教师课次列表（契约 GET /v1/teacher/lessons，from/to 可选，UTC 半开区间 [from, to)）。 */
    public List<TeacherLessonView> listForTeacher(long accountId, Instant from, Instant to) {
        long teacherId = requireTeacherId(accountId);
        return lessonRepository.listByTeacher(teacherId, from, to).stream()
                .map(this::viewOf)
                .toList();
    }

    // ---------------------------------------------------------------- helpers

    private long requireTeacherId(long accountId) {
        return teacherRepository.findIdByAccountId(accountId)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "当前账号不是教师"));
    }

    private TeacherLessonView viewOf(Lesson lesson) {
        StudentProfile student = studentRepository.findById(lesson.studentId()).orElse(null);
        return new TeacherLessonView(lesson.lessonNo(), lesson.orderNo(), lesson.status().name(),
                lesson.scheduledStart(), lesson.scheduledEnd(), lesson.mode(),
                student == null ? null : student.nickname(),
                student != null && student.minorFlag(),
                List.of(),
                lesson.confirmDeadline(), lesson.teacherCheckinAt(),
                lesson.noShowParty(), lesson.noShowAt(), lesson.refundRatioBps());
    }
}
