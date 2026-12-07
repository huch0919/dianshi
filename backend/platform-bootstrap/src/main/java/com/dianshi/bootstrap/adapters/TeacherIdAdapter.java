package com.dianshi.bootstrap.adapters;

import java.util.OptionalLong;

import com.dianshi.catalog.domain.TeacherRepository;
import com.dianshi.reputation.export.TeacherIdPort;
import org.springframework.stereotype.Component;

/**
 * 适配 reputation 导出端口的教师编号解析（T105）。
 */
@Component
public class TeacherIdAdapter implements TeacherIdPort {

    private final TeacherRepository teacherRepository;

    public TeacherIdAdapter(TeacherRepository teacherRepository) {
        this.teacherRepository = teacherRepository;
    }

    @Override
    public OptionalLong findTeacherId(String teacherNo) {
        return teacherRepository.findIdByTeacherNo(teacherNo)
                .map(OptionalLong::of)
                .orElseGet(OptionalLong::empty);
    }
}
