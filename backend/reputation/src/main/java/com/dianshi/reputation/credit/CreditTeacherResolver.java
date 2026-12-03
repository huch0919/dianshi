package com.dianshi.reputation.credit;

import java.util.List;

/**
 * 活跃教师解析器（T070 快照任务的教师清单来源，SPI 接口）。
 * <p>
 * 由 catalog 模块适配实现（reputation 不直接依赖 catalog 仓储，保持模块边界）。
 */
public interface CreditTeacherResolver {

    /** 全量 ACTIVE 教师账号 id 清单（快照任务按此逐一生成）。 */
    List<Long> resolveActiveTeacherIds();
}
