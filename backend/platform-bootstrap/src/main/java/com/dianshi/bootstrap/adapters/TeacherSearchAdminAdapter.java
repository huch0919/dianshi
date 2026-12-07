package com.dianshi.bootstrap.adapters;

import com.dianshi.catalog.search.TeacherIndexPort;
import com.dianshi.ops.action.TeacherSearchAdminPort;
import org.springframework.stereotype.Component;

/**
 * 适配 ops 的索引管理端口到 catalog 的 ES 同步（T089）。
 */
@Component
public class TeacherSearchAdminAdapter implements TeacherSearchAdminPort {

    private final TeacherIndexPort teacherIndexPort;

    public TeacherSearchAdminAdapter(TeacherIndexPort teacherIndexPort) {
        this.teacherIndexPort = teacherIndexPort;
    }

    @Override
    public void removeFromIndex(String teacherNo) {
        teacherIndexPort.removeTeacher(teacherNo);
    }

    @Override
    public void applyDownweight(String teacherNo) {
        teacherIndexPort.downweightTeacher(teacherNo);
    }
}
