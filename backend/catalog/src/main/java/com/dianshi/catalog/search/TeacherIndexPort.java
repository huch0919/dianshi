package com.dianshi.catalog.search;

import com.dianshi.catalog.domain.Teacher;

/**
 * 教师 ES 索引同步端口：审核服务与到期扫描依赖该接口，实现为 {@code ElasticsearchTeacherIndex}。
 * 实现须保证 ES 不可用时只记告警、不阻断业务主流程。
 */
public interface TeacherIndexPort {

    /** 仅 APPROVED 教师入索引；非 APPROVED 直接忽略。 */
    void indexTeacher(Teacher teacher);

    /** 从索引移除教师（不存在时静默）。 */
    void removeTeacher(String teacherNo);

    /** 降权：降低该教师在检索结果中的排序权重（不存在时静默）。 */
    void downweightTeacher(String teacherNo);
}
