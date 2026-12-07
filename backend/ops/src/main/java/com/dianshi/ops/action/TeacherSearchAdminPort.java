package com.dianshi.ops.action;

/**
 * 教师推荐索引管理端口（T089）：由 catalog 的索引同步适配实现。
 * <p>ops 不直连 catalog 仓储，仅通过本端口影响推荐可见性。</p>
 */
public interface TeacherSearchAdminPort {

    /** 从教师索引移除（冻结/清退）：移除后检索零命中。 */
    void removeFromIndex(String teacherNo);

    /** 降权：降低该教师在检索结果中的排序权重。 */
    void applyDownweight(String teacherNo);
}
