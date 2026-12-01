CREATE TABLE IF NOT EXISTS account (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    account_no    VARCHAR(32)     NOT NULL COMMENT '对外账号编号',
    username      VARCHAR(64)     NOT NULL COMMENT '登录名',
    password_hash VARCHAR(128)    NULL COMMENT 'BCrypt 摘要，M1 dev 阶段免密登录允许为空',
    role          VARCHAR(16)     NOT NULL COMMENT '角色：GUARDIAN/TEACHER/OPS',
    status        VARCHAR(16)     NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE/DISABLED',
    created_at    DATETIME(3)     NOT NULL COMMENT '创建时间（UTC）',
    updated_at    DATETIME(3)     NOT NULL COMMENT '更新时间（UTC）',
    version       BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_account_no (account_no),
    UNIQUE KEY uk_username (username),
    KEY idx_role (role)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '账号表：家长/教师/运营统一登录主体';
