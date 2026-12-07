-- T085：争议与仲裁（data-model §11），7 个工作日未裁决自动退款家长
CREATE TABLE IF NOT EXISTS dispute (
    id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    dispute_no           VARCHAR(32)     NOT NULL COMMENT '争议业务编号',
    order_no             VARCHAR(32)     NOT NULL COMMENT '订单业务编号',
    lesson_no            VARCHAR(32)     NULL COMMENT '课次级争议',
    initiator_role       VARCHAR(16)     NOT NULL COMMENT 'GUARDIAN/TEACHER',
    initiator_account_id BIGINT UNSIGNED NOT NULL COMMENT '发起方账号',
    reason_code          VARCHAR(32)     NOT NULL COMMENT 'NO_SHOW/EFFECT/SAFETY/BILLING/OTHER',
    statement            VARCHAR(2000)   NOT NULL COMMENT '发起方陈述',
    evidence             JSON            NULL COMMENT '证据引用',
    status               VARCHAR(16)     NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/EVIDENCE/DECIDING/DECIDED/CLOSED',
    decide_deadline      DATETIME(3)     NOT NULL COMMENT '裁决截止（7 个工作日，UTC）',
    decided_at           DATETIME(3)     NULL COMMENT '裁决时间',
    decision_code        VARCHAR(32)     NULL COMMENT '裁决结果码',
    created_at           DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_dispute_no (dispute_no),
    KEY idx_status_deadline (status, decide_deadline)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '争议与仲裁';
