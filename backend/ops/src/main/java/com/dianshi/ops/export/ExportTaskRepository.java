package com.dianshi.ops.export;

import java.util.Optional;

/**
 * 导出任务仓储（T090）。
 */
public interface ExportTaskRepository {

    ExportTask save(ExportTask task);

    Optional<ExportTask> findByTaskNo(String taskNo);
}
