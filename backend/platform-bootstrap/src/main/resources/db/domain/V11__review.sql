-- T068：评价表（M5 reputation 评价域，data-model §9）
-- 风格沿用 V10：InnoDB + utf8mb4_0900_ai_ci，DATETIME(3) 统一 UTC 语义，version 乐观锁。
-- 一单一评：uk_order_reviewer (lesson_no, reviewer_role, reviewer_account_id)。
-- 冗余 teacher_id 支持按教师聚合（idx_teacher_created）；防刷权重默认 10000 bps（100%）。

CREATE TABLE IF NOT EXISTS review (
    id                 BIGINT UNSIGNED   NOT NULL AUTO_INCREMENT COMMENT '主键',
    review_no          VARCHAR(32)       NOT NULL COMMENT '评价业务编号',
    order_no           VARCHAR(32)       NOT NULL COMMENT '所属订单（`order`.order_no）',
    lesson_no          VARCHAR(32)       NOT NULL COMMENT '课次业务编号（必须为已消课课次）',
    teacher_id         BIGINT UNSIGNED   NOT NULL COMMENT '冗余自所属课次，用于按教师聚合',
    reviewer_role      VARCHAR(16)       NOT NULL COMMENT '评价角色 GUARDIAN/STUDENT/TEACHER',
    reviewer_account_id BIGINT UNSIGNED  NOT NULL COMMENT '评价人账号 id（account.id）',
    scores             JSON              NOT NULL COMMENT '四维评分 clarity/patience/effectiveness/punctuality（1–5）',
    content            VARCHAR(1000)     NULL COMMENT '评价正文（可空）',
    weight_bps         INT UNSIGNED      NOT NULL DEFAULT 10000 COMMENT '防刷权重 0–10000 bps（10000 = 全权重）',
    weight_reason      VARCHAR(64)       NULL COMMENT '降权原因 RELATED_PARTY/SAME_DEVICE/NO_FULFILLMENT 等',
    proxy_flag         TINYINT(1)        NOT NULL DEFAULT 0 COMMENT '家长代评标记（学生 <12 岁由家长代评）',
    status             VARCHAR(16)       NOT NULL DEFAULT 'PUBLISHED' COMMENT 'PUBLISHED/HIDDEN/BLOCKED',
    created_at         DATETIME(3)       NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at         DATETIME(3)       NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version            BIGINT            NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_review_no (review_no),
    UNIQUE KEY uk_order_reviewer (lesson_no, reviewer_role, reviewer_account_id),
    KEY idx_teacher_created (teacher_id, created_at),
    KEY idx_order (order_no),
    KEY idx_status_weight (status, weight_bps),
    CONSTRAINT ck_review_weight_bps CHECK (weight_bps <= 10000)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '课次评价（一单一评 uk_order_reviewer；防刷权重默认 10000 bps）';
