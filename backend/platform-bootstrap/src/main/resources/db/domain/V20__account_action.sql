-- T087：运营处置动作（降权/冻结/清退），冻结与清退强制双人复核
CREATE TABLE IF NOT EXISTS account_action (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    action_no      VARCHAR(32)     NOT NULL COMMENT '处置单号',
    target_no      VARCHAR(32)     NOT NULL COMMENT '目标业务编号（教师/家长）',
    action_type    VARCHAR(16)     NOT NULL COMMENT 'DOWNWEIGHT/FREEZE/REMOVE',
    status         VARCHAR(16)     NOT NULL DEFAULT 'PENDING_REVIEW' COMMENT 'PENDING_REVIEW/APPROVED/REJECTED',
    reason         VARCHAR(255)    NOT NULL COMMENT '处置理由（必填）',
    requester_id   BIGINT UNSIGNED NOT NULL COMMENT '提交人账号',
    reviewer_id    BIGINT UNSIGNED NULL COMMENT '复核人账号（必须与提交人不同）',
    created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    reviewed_at    DATETIME(3)     NULL COMMENT '复核时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_action_no (action_no),
    KEY idx_target_time (target_no, created_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '运营处置动作';
