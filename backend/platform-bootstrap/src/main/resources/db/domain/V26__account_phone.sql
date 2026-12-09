-- T012：账号-手机号映射（002 移动端，data-model §1.1）
-- FR-121「手机号命中既有家长账号则绑定、否则自动开通」的前置基座：
-- account 表现状不存手机号，Web/dev 账号无法按手机号反查，仅靠
-- wechat_binding.phone_hash 只覆盖已绑定过的微信。本表补齐「手机号→账号」解析。
-- 手机号明文 MUST NOT 入域库：phone_ref 指向 ds_pii.pii_person.person_ref，
-- phone_hash 与 wechat_binding.phone_hash 同盐口径（加盐 SHA-256，不可逆）。

CREATE TABLE IF NOT EXISTS account_phone (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    account_id  BIGINT UNSIGNED NOT NULL COMMENT '关联 account.id（应用层保证）',
    phone_hash  CHAR(64)        NOT NULL COMMENT '手机号加盐 SHA-256（与 wechat_binding.phone_hash 同盐）',
    phone_ref   VARCHAR(32)     NOT NULL COMMENT '指向 ds_pii.pii_person.person_ref（手机号密文）',
    source      VARCHAR(16)     NOT NULL COMMENT '写入来源：WECHAT_BIND/MANUAL（供审计）',
    created_at  DATETIME(3)     NOT NULL COMMENT '创建时间（UTC）',
    updated_at  DATETIME(3)     NOT NULL COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_phone_hash (phone_hash),
    KEY idx_account (account_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '账号手机号映射（不可逆哈希 + PII 引用）';
