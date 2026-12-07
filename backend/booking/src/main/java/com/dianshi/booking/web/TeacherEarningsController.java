package com.dianshi.booking.web;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import com.dianshi.booking.app.EarningsPage;
import com.dianshi.booking.app.LessonFinishService;
import com.dianshi.booking.app.SwitchTeacherService;
import com.dianshi.booking.app.TeacherEarningsService;
import com.dianshi.booking.app.TeacherLessonView;
import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.common.audit.AuditContext;
import com.dianshi.common.error.ApiResult;
import com.dianshi.common.error.BusinessException;
import com.dianshi.common.error.ErrorCode;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 教师端履约与收入接口（契约 /v1/teacher/**，TEACHER 角色由 AuthInterceptor 按路径前缀保证）：
 * 课次列表 200、完课提交 202、收入明细 200。当前账号取自 {@link AuditContext}。
 */
@RestController
@RequestMapping("/v1/teacher")
public class TeacherEarningsController {

    private final LessonFinishService lessonFinishService;
    private final TeacherEarningsService teacherEarningsService;
    private final SwitchTeacherService switchTeacherService;
    private final TeacherRepository teacherRepository;

    public TeacherEarningsController(LessonFinishService lessonFinishService,
                                     TeacherEarningsService teacherEarningsService,
                                     SwitchTeacherService switchTeacherService,
                                     TeacherRepository teacherRepository) {
        this.lessonFinishService = lessonFinishService;
        this.teacherEarningsService = teacherEarningsService;
        this.switchTeacherService = switchTeacherService;
        this.teacherRepository = teacherRepository;
    }

    /** 教师课次列表（契约 GET /v1/teacher/lessons，from/to 可选）：仅昵称，未成年人信息脱敏。 */
    @GetMapping("/lessons")
    public ApiResult<List<TeacherLessonView>> listLessons(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(lessonFinishService.listForTeacher(
                currentAccountId(), startOfDay(from), startOfDay(to == null ? null : to.plusDays(1))));
    }

    /** 提交完课（契约 POST /v1/teacher/lessons/{lessonNo}/finish，202）：进入待家长确认。 */
    @PostMapping("/lessons/{lessonNo}/finish")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResult<TeacherLessonView> finishLesson(@PathVariable String lessonNo,
                                                     @RequestBody(required = false) LessonFinishCommand command) {
        if (command != null && command.summary() != null && command.summary().length() > 500) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "完课小结最长 500 字");
        }
        return ApiResult.ok(lessonFinishService.finish(lessonNo, currentAccountId()));
    }

    /** 收入明细（契约 GET /v1/teacher/earnings，from/to 可选）：按课次含平台服务费与期内到手合计。 */
    @GetMapping("/earnings")
    public ApiResult<EarningsPage> listEarnings(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResult.ok(teacherEarningsService.earnings(
                currentAccountId(), startOfDay(from), startOfDay(to == null ? null : to.plusDays(1))));
    }

    /** 换师通知（契约 V7：教师端仅见原因码与脱敏描述，不含家长/学生信息）。 */
    @GetMapping("/switch-notices")
    public ApiResult<List<SwitchTeacherService.SwitchNotice>> listSwitchNotices() {
        long accountId = currentAccountId();
        long teacherId = teacherRepository.findByAccountId(accountId)
                .flatMap(teacher -> teacherRepository.findIdByTeacherNo(teacher.teacherNo()))
                .orElseThrow(() -> new BusinessException(ErrorCode.FORBIDDEN, "当前账号不是教师"));
        return ApiResult.ok(switchTeacherService.listForTeacher(teacherId));
    }

    private long currentAccountId() {
        Long accountId = AuditContext.actorAccountId();
        if (accountId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "未认证或登录已过期");
        }
        return accountId;
    }

    /** 契约查询参数为日期：转 UTC 半开区间瞬时值（to 取次日零点，含 to 当天全天）。 */
    private static Instant startOfDay(LocalDate date) {
        return date == null ? null : date.atStartOfDay(ZoneOffset.UTC).toInstant();
    }
}
