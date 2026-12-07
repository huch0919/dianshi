-- T112：运营工单（退款人工补偿等），ds_domain。
-- 同一目标同一类型仅保留一条未关闭工单（业务幂等由 OpsCaseService 保证，uk_case_no 兜底编号）。
CREATE TABLE IF NOT EXISTS ops_case (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    case_no      VARCHAR(32)     NOT NULL COMMENT '工单编号',
    type         VARCHAR(32)     NOT NULL COMMENT 'REFUND_COMPENSATION 等',
    target_no    VARCHAR(64)     NOT NULL COMMENT '处置目标（退款单号/订单号等）',
    status       VARCHAR(16)     NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/HANDLING/CLOSED',
    sla_deadline DATETIME(3)     NOT NULL COMMENT 'SLA 截止时间（UTC）',
    detail       JSON            NULL COMMENT '工单明细（失败原因等）',
    created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version      BIGINT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_case_no (case_no),
    KEY idx_target_type_status (target_no, type, status)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '运营工单';
