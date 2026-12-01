CREATE TABLE IF NOT EXISTS idempotency_record (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    idem_key     VARCHAR(96)     NOT NULL COMMENT '幂等键：orderNo:action[:lessonNo]',
    scope        VARCHAR(32)     NOT NULL COMMENT 'ORDER/LESSON/SETTLE/REFUND',
    request_hash CHAR(64)        NOT NULL COMMENT '请求体 SHA-256 摘要',
    result_ref   VARCHAR(64)     NULL COMMENT '首次结果引用，空表示处理中',
    created_at   DATETIME(3)     NOT NULL COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_idem (idem_key),
    KEY idx_created (created_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '幂等记录';
