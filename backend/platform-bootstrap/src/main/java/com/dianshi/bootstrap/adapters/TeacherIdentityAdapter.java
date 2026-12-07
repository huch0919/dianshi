package com.dianshi.bootstrap.adapters;

import java.util.Optional;

import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.ops.export.CurrentTeacherPort;
import com.dianshi.reputation.app.LessonContextPort;
import com.dianshi.reputation.credit.TeacherIdentityPort;
import com.dianshi.booking.domain.Lesson;
import com.dianshi.booking.domain.LessonRepository;
import com.dianshi.booking.domain.OrderRepository;
import org.springframework.stereotype.Component;

/**
 * 教师身份与课次上下文适配（T066/T090/T106 控制器）：
 * 解析当前账号对应教师，以及课次归属的订单/教师/家长。
 */
@Component
public class TeacherIdentityAdapter implements TeacherIdentityPort, CurrentTeacherPort, LessonContextPort {

    private final TeacherRepository teacherRepository;
    private final LessonRepository lessonRepository;
    private final OrderRepository orderRepository;

    public TeacherIdentityAdapter(TeacherRepository teacherRepository,
                                  LessonRepository lessonRepository,
                                  OrderRepository orderRepository) {
        this.teacherRepository = teacherRepository;
        this.lessonRepository = lessonRepository;
        this.orderRepository = orderRepository;
    }

    @Override
    public Optional<TeacherIdentity> byAccountId(long accountId) {
        return teacherRepository.findByAccountId(accountId)
                .flatMap(teacher -> teacherRepository.findIdByTeacherNo(teacher.teacherNo())
                        .map(id -> new TeacherIdentity(teacher.teacherNo(), id)));
    }

    @Override
    public Optional<String> teacherNoOf(long accountId) {
        return teacherRepository.findByAccountId(accountId).map(teacher -> teacher.teacherNo());
    }

    @Override
    public Optional<LessonContext> byLessonNo(String lessonNo) {
        Optional<Lesson> lesson = lessonRepository.findByLessonNo(lessonNo);
        if (lesson.isEmpty()) {
            return Optional.empty();
        }
        Lesson value = lesson.get();
        return orderRepository.findByOrderNo(value.orderNo())
                .map(order -> new LessonContext(order.orderNo(), value.teacherId(),
                        order.guardianAccountId()));
    }
}
