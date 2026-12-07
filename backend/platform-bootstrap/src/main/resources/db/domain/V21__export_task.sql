-- T090：教师/家长导出任务（24 小时下载凭证 + 文件摘要）
CREATE TABLE IF NOT EXISTS export_task (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    task_no        VARCHAR(40)     NOT NULL COMMENT '导出任务号',
    subject_no     VARCHAR(32)     NOT NULL COMMENT '导出主体编号',
    subject_type   VARCHAR(16)     NOT NULL COMMENT 'TEACHER/GUARDIAN/STUDENT',
    includes       VARCHAR(255)    NOT NULL COMMENT '数据类别清单（逗号分隔）',
    status         VARCHAR(16)     NOT NULL DEFAULT 'CREATED' COMMENT 'CREATED/RUNNING/DONE/FAILED',
    file_digest    CHAR(64)        NOT NULL COMMENT '导出文件 SHA-256 十六进制摘要',
    download_token VARCHAR(64)     NOT NULL COMMENT '下载凭证（24 小时有效）',
    created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    expires_at     DATETIME(3)     NOT NULL COMMENT '下载凭证过期时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_task_no (task_no),
    KEY idx_subject_time (subject_no, created_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '数据导出任务';
