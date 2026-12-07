-- T060：日对账批次表（ds_settlement）。
-- data-model §12：batch_no、biz_date、expected_amount、actual_amount、diff_amount、status(OK/DIFF)、detail JSON、uk_biz_date。
CREATE TABLE IF NOT EXISTS reconcile_batch (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    batch_no        VARCHAR(32)     NOT NULL COMMENT '对账批次号',
    biz_date        DATE            NOT NULL COMMENT '业务日期（UTC）',
    expected_amount BIGINT          NOT NULL COMMENT '期望金额（分）：台账 ESCROW_IN 累计',
    actual_amount   BIGINT          NOT NULL COMMENT '实际金额（分）：托管账户 total_in 累计',
    diff_amount     BIGINT          NOT NULL COMMENT '差额（分）= expected − actual，非零即 DIFF',
    status          VARCHAR(8)      NOT NULL DEFAULT 'OK' COMMENT 'OK/DIFF',
    detail          JSON            NULL COMMENT '对账明细快照',
    created_at      DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at      DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_biz_date (biz_date),
    UNIQUE KEY uk_batch_no (batch_no)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '日对账批次（差异非零阻断当日结算）';
