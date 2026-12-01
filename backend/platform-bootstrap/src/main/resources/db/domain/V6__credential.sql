-- T020：教师资质材料（M1 本地存储，元数据落库）
CREATE TABLE IF NOT EXISTS credential (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    credential_no VARCHAR(32)     NOT NULL COMMENT '资质业务编号',
    teacher_no    VARCHAR(32)     NOT NULL COMMENT '所属教师业务编号',
    type          VARCHAR(32)     NOT NULL COMMENT '类型：TEACHER_QUALIFICATION/PROFESSIONAL/DEGREE',
    cert_no       VARCHAR(64)     NULL COMMENT '证书编号',
    issued_at     DATE            NULL COMMENT '发证日期',
    expire_at     DATE            NULL COMMENT '到期日期',
    channel       VARCHAR(32)     NOT NULL DEFAULT 'MANUAL' COMMENT '核验渠道：M1 固定 MANUAL',
    verified_at   DATETIME(3)     NULL COMMENT '核验时间（UTC），NULL 表示未核验',
    file_ref      VARCHAR(255)    NOT NULL COMMENT '材料文件相对路径（uploads/{teacherNo}/{credentialNo}.{ext}）',
    status        VARCHAR(16)     NOT NULL DEFAULT 'SUBMITTED' COMMENT '状态：SUBMITTED/VERIFIED/REJECTED',
    created_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version       BIGINT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_credential_no (credential_no),
    KEY idx_teacher (teacher_no)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '教师资质材料';
