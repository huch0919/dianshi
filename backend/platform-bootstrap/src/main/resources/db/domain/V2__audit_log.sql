CREATE TABLE IF NOT EXISTS audit_log (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    actor_account_id BIGINT UNSIGNED NULL COMMENT '操作人账号，系统任务为空',
    actor_role       VARCHAR(16)     NOT NULL COMMENT '操作角色',
    action           VARCHAR(64)     NOT NULL COMMENT '动作编码',
    target_no        VARCHAR(64)     NULL COMMENT '目标业务编号',
    `before`         JSON            NULL COMMENT '变更前快照',
    `after`          JSON            NULL COMMENT '变更后快照',
    reason           VARCHAR(255)    NULL COMMENT '原因',
    created_at       DATETIME(3)     NOT NULL COMMENT '发生时间',
    PRIMARY KEY (id),
    KEY idx_target (target_no, created_at),
    KEY idx_actor (actor_account_id, created_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '审计日志，只追加';

CREATE TRIGGER audit_log_no_update
    BEFORE UPDATE
    ON audit_log
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is append-only';

CREATE TRIGGER audit_log_no_delete
    BEFORE DELETE
    ON audit_log
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'audit_log is append-only';
