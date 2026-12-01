CREATE TABLE IF NOT EXISTS outbox_message (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键，兼作投递顺序',
    event_type    VARCHAR(64)     NOT NULL COMMENT '事件类型',
    aggregate_no  VARCHAR(64)     NOT NULL COMMENT '聚合业务编号',
    payload       JSON            NOT NULL COMMENT '事件载荷',
    status        VARCHAR(16)     NOT NULL COMMENT 'PENDING/SENT/FAILED',
    retry_count   INT UNSIGNED    NOT NULL DEFAULT 0 COMMENT '已重试次数',
    next_retry_at DATETIME(3)     NULL COMMENT '下次重试时间，空表示立即可发',
    PRIMARY KEY (id),
    KEY idx_status_retry (status, next_retry_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '本地消息表';
