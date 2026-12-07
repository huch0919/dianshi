-- T094：换师记录（家长发起换师，退款未消课部分；同包换师次数累计）
CREATE TABLE IF NOT EXISTS teacher_switch (
    id                       BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    switch_no                VARCHAR(32)     NOT NULL COMMENT '换师单号',
    order_no                 VARCHAR(32)     NOT NULL COMMENT '订单编号（同一课时包）',
    teacher_id               BIGINT UNSIGNED NOT NULL COMMENT '被换下的教师 id',
    reason_code              VARCHAR(32)     NOT NULL COMMENT '换师原因码',
    refundable_amount        BIGINT          NOT NULL COMMENT '未消课可退金额（分）',
    pending_arbitration_amount BIGINT        NOT NULL COMMENT '待仲裁金额（分）',
    created_at               DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_switch_no (switch_no),
    KEY idx_order (order_no),
    KEY idx_teacher_time (teacher_id, created_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '换师记录';
