-- T007：订阅消息一次性授权票据（002 移动端，data-model §3）
-- 微信语义「一次授权一次下发」：票据显式建模并核销。
-- uk_dedupe 在库层兜底 FR-116 去重（biz_ref 为空时依赖 Redis SETNX）。

CREATE TABLE IF NOT EXISTS subscribe_grant (
    id                    BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    grant_no              VARCHAR(32)     NOT NULL COMMENT '票据编号（SG+时间戳+随机段）',
    receiver_account_id   BIGINT UNSIGNED NOT NULL COMMENT '订阅人账号（关联 account.id）',
    event_type            VARCHAR(32)     NOT NULL COMMENT 'LESSON_REMINDER/CONFIRM_LESSON_NUDGE/VERIFY_RESULT/REFUND_PROGRESS（白名单，应用层校验）',
    template_id           VARCHAR(64)     NOT NULL COMMENT '微信订阅消息模板 ID（来自配置中心，不硬编码）',
    status                VARCHAR(16)     NOT NULL COMMENT 'PENDING/SENT/FAILED/EXPIRED',
    biz_ref               VARCHAR(64)     NULL COMMENT '业务引用（lessonNo/orderNo），用于去重与溯源',
    sent_at               DATETIME(3)     NULL COMMENT '实际下发时间',
    fail_reason           VARCHAR(256)    NULL COMMENT '下发失败原因（微信 errcode/errmsg），仅日志用途',
    created_at            DATETIME(3)     NOT NULL COMMENT '创建时间（UTC）',
    updated_at            DATETIME(3)     NOT NULL COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_grant_no (grant_no),
    UNIQUE KEY uk_dedupe (receiver_account_id, event_type, biz_ref),
    KEY idx_status_created (status, created_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '订阅消息一次性授权票据';
