-- T005：微信身份与平台账号绑定（002 移动端，data-model §1）
-- 唯一性约束是本表核心价值：一微信一账号一角色（FR-101/FR-102）。
-- 解绑置 UNBOUND 保留历史，禁止物理删除（宪法留痕要求）。
-- 手机号明文 MUST NOT 入本库：phone_ref 指向 ds_pii.pii_person.person_ref，
-- phone_hash 为加盐 SHA-256，仅用于不可逆查找（二次放号校验）。

CREATE TABLE IF NOT EXISTS wechat_binding (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    binding_no  VARCHAR(32)     NOT NULL COMMENT '对外绑定编号（WB+时间戳+随机段）',
    openid      VARCHAR(64)     NOT NULL COMMENT '微信 OpenID（本小程序内唯一）',
    unionid     VARCHAR(64)     NULL COMMENT '跨应用标识（本期预留，可空）',
    account_id  BIGINT UNSIGNED NOT NULL COMMENT '关联 account.id（应用层保证，不建外键）',
    role        VARCHAR(16)     NOT NULL COMMENT '冗余 account.role：GUARDIAN/TEACHER，绑定冲突快速判定',
    phone_ref   VARCHAR(32)     NULL COMMENT '指向 ds_pii.pii_person.person_ref（手机号密文）',
    phone_hash  CHAR(64)        NULL COMMENT '手机号加盐 SHA-256，仅用于不可逆查找',
    status      VARCHAR(16)     NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/UNBOUND',
    bound_at    DATETIME(3)     NOT NULL COMMENT '绑定时间（UTC）',
    unbound_at  DATETIME(3)     NULL COMMENT '解绑时间（保留历史，禁止物理删除）',
    created_at  DATETIME(3)     NOT NULL COMMENT '创建时间（UTC）',
    updated_at  DATETIME(3)     NOT NULL COMMENT '更新时间（UTC）',
    version     BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '乐观锁',
    PRIMARY KEY (id),
    UNIQUE KEY uk_binding_no (binding_no),
    UNIQUE KEY uk_openid (openid),
    UNIQUE KEY uk_unionid (unionid),
    KEY idx_account (account_id, status),
    KEY idx_phone_hash (phone_hash)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '微信身份与平台账号绑定关系';
