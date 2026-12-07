-- T082：上门课次保险绑定（保费计入平台服务费口径，不额外向家长收费）
CREATE TABLE IF NOT EXISTS policy_binding (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    policy_no    VARCHAR(32)     NOT NULL COMMENT '保单号',
    lesson_no    VARCHAR(32)     NOT NULL COMMENT '课次业务编号（lesson.lesson_no）',
    premium_fen  BIGINT          NOT NULL COMMENT '保费（分，从平台服务费内列支）',
    status       VARCHAR(16)     NOT NULL DEFAULT 'BOUND' COMMENT 'BOUND/CANCELED',
    created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_policy_no (policy_no),
    UNIQUE KEY uk_policy_lesson (lesson_no),
    CONSTRAINT ck_policy_premium CHECK (premium_fen >= 0)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '上门课次保险绑定';
