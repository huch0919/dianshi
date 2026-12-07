-- T106：积分兑换记录（只产权益、不产资金；data-model §10）
-- 约束：本表无任何金额字段；item_type 固定三值白名单；兑换不写/不触发 settlement_ledger。
-- 同一教师同一权益同时只允许一条生效记录：active_marker 在 status='APPLIED' 时为 1，否则 NULL，
-- 借助 MySQL「唯一索引允许多个 NULL」实现「只约束生效记录、不阻断历史」。

CREATE TABLE IF NOT EXISTS credit_redemption (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    redemption_no VARCHAR(32)     NOT NULL COMMENT '兑换单号',
    teacher_id    BIGINT UNSIGNED NOT NULL COMMENT '教师 id（teacher.id）',
    item_type     VARCHAR(24)     NOT NULL COMMENT 'EXPOSURE_QUOTA/PRIORITY_BOOST/FEE_TIER',
    cost_points   INT             NOT NULL COMMENT '消耗积分（>0，非金额）',
    snapshot_id   BIGINT UNSIGNED NULL COMMENT '兑换依据的快照 id（可复算余额）',
    benefit_value VARCHAR(32)     NOT NULL COMMENT '权益参数（配额数/优先级等级/档位码）',
    status        VARCHAR(12)     NOT NULL DEFAULT 'APPLIED' COMMENT 'APPLIED/EXPIRED/REVOKED',
    effective_from DATETIME(3)    NOT NULL COMMENT '生效时间（UTC）',
    expires_at    DATETIME(3)     NULL COMMENT '到期时间（FEE_TIER 为 NULL，按自然月滚动）',
    active_marker TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'APPLIED' THEN 1 ELSE NULL END) STORED
                  COMMENT '生效标记：仅约束 APPLIED 唯一',
    created_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '入库时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_redemption_no (redemption_no),
    UNIQUE KEY uk_active_item (teacher_id, item_type, active_marker),
    KEY idx_teacher_time (teacher_id, effective_from),
    CONSTRAINT ck_credit_redemption_item CHECK (item_type IN ('EXPOSURE_QUOTA', 'PRIORITY_BOOST', 'FEE_TIER')),
    CONSTRAINT ck_credit_redemption_status CHECK (status IN ('APPLIED', 'EXPIRED', 'REVOKED')),
    CONSTRAINT ck_credit_redemption_cost CHECK (cost_points > 0)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '积分兑换记录（只产权益，无金额字段）';
