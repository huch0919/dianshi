package com.dianshi.ops.export;

import java.time.Instant;
import java.util.List;

/**
 * 导出任务（表 {@code export_task}，T090）。
 *
 * @param taskNo        任务号
 * @param subjectNo     导出主体编号
 * @param subjectType   主体类型 TEACHER/GUARDIAN/STUDENT
 * @param includes      数据类别清单
 * @param status        任务状态 CREATED/RUNNING/DONE/FAILED
 * @param fileDigest    导出文件 SHA-256 摘要
 * @param downloadToken 下载凭证（24 小时有效）
 * @param createdAt     创建时间
 * @param expiresAt     凭证过期时间
 */
public record ExportTask(
        Long id,
        String taskNo,
        String subjectNo,
        String subjectType,
        List<String> includes,
        String status,
        String fileDigest,
        String downloadToken,
        Instant createdAt,
        Instant expiresAt) {

    /** 契约 ExportTask.status 枚举。 */
    public enum Status {
        CREATED, RUNNING, DONE, FAILED
    }
}
