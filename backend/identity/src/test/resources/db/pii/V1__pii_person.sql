-- PII 库（ds_pii）表结构：敏感字段只以 AES-256-GCM 密文落库，业务表仅保存 *_ref 引用。
-- 密文格式：[1 字节 keyVersion][12 字节随机 nonce][密文 + 16 字节 GCM tag]，密钥版本化支持轮换。
-- 注意：本文件为 platform-bootstrap/db/pii/V1__pii_person.sql 的测试副本，修改主迁移时必须同步。

CREATE TABLE IF NOT EXISTS pii_person (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    person_ref    VARCHAR(32)     NOT NULL COMMENT '主体引用，业务表仅存该引用',
    real_name_enc VARBINARY(256)  NULL COMMENT '真实姓名密文',
    id_card_enc   VARBINARY(256)  NULL COMMENT '身份证号密文',
    phone_enc     VARBINARY(256)  NULL COMMENT '手机号密文',
    address_enc   VARBINARY(1024) NULL COMMENT '住址密文',
    key_version   INT             NOT NULL COMMENT '加密所用主密钥版本',
    minor_flag    TINYINT(1)      NOT NULL COMMENT '未成年人标记 0/1',
    created_at    DATETIME(3)     NOT NULL COMMENT '创建时间（UTC）',
    updated_at    DATETIME(3)     NOT NULL COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_person_ref (person_ref)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = 'PII 主体（字段级加密，密钥版本化）';

CREATE TABLE IF NOT EXISTS pii_guardian_consent (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    consent_ref VARCHAR(32)     NOT NULL COMMENT '同意记录引用',
    person_ref  VARCHAR(32)     NOT NULL COMMENT '关联 pii_person.person_ref',
    scope       JSON            NOT NULL COMMENT '授权域清单',
    granted_at  DATETIME(3)     NOT NULL COMMENT '授予时间（UTC）',
    revoked_at  DATETIME(3)     NULL COMMENT '撤销时间（UTC），空表示仍有效',
    channel     VARCHAR(32)     NOT NULL COMMENT '授予渠道',
    created_at  DATETIME(3)     NOT NULL COMMENT '创建时间（UTC）',
    updated_at  DATETIME(3)     NOT NULL COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_consent_ref (consent_ref),
    KEY idx_person (person_ref)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '监护人同意记录';

CREATE TABLE IF NOT EXISTS pii_device_fingerprint (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    fingerprint_hash CHAR(64)        NOT NULL COMMENT '设备指纹 SHA-256 十六进制摘要',
    account_id       BIGINT UNSIGNED NOT NULL COMMENT '关联账号',
    last_seen        DATETIME(3)     NOT NULL COMMENT '最近出现时间（UTC）',
    created_at       DATETIME(3)     NOT NULL COMMENT '创建时间（UTC）',
    updated_at       DATETIME(3)     NOT NULL COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_fp_account (fingerprint_hash, account_id),
    KEY idx_fp (fingerprint_hash)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '设备指纹（评价权重与防刷）';
