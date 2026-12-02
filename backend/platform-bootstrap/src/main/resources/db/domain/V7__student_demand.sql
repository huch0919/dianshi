CREATE TABLE IF NOT EXISTS student_profile (
    id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    student_no          VARCHAR(32)     NOT NULL COMMENT '业务编号',
    guardian_account_id BIGINT UNSIGNED NOT NULL COMMENT '家长账户（identity 账户）',
    person_ref          VARCHAR(32)     NOT NULL COMMENT '指向 pii_person.person_ref，未成年人姓名/生日在 ds_pii',
    nickname            VARCHAR(32)     NOT NULL COMMENT '展示昵称',
    grade_band          VARCHAR(16)     NOT NULL COMMENT '学段：PRIMARY/JUNIOR/SENIOR/ADULT',
    grade_year          VARCHAR(16)     NULL COMMENT '年级（如 G8）',
    minor_flag          TINYINT(1)      NOT NULL DEFAULT 1 COMMENT '是否未成年人，由 grade_band 派生（PRIMARY/JUNIOR=1），不采集出生日期',
    consent_ref         VARCHAR(32)     NULL COMMENT '指向 pii_guardian_consent.consent_ref，未成年人建档必填',
    status              VARCHAR(16)     NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/ARCHIVED',
    created_at          DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at          DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version             BIGINT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_student_no (student_no),
    KEY idx_guardian (guardian_account_id),
    KEY idx_minor (minor_flag)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '学生档案';

-- 需求档案（版本化）：demand_no 标识同一需求的版本链，多行共享（每行一个版本），
-- 行级唯一性由 uk_student_version (student_id, version) 承载，故不设 demand_no 唯一索引。
CREATE TABLE IF NOT EXISTS demand_profile (
    id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    demand_no        VARCHAR(32)     NOT NULL COMMENT '业务编号（版本链标识，修改档案共用）',
    student_id       BIGINT UNSIGNED NOT NULL COMMENT '学生档案 id',
    version          INT UNSIGNED    NOT NULL COMMENT '档案版本号（每次修改 +1）',
    weak_subjects    JSON            NOT NULL COMMENT '薄弱科目编码数组',
    personality_tags JSON            NOT NULL COMMENT '性格特征标签',
    learning_goal    VARCHAR(255)    NOT NULL COMMENT '学习目标（家长原文）',
    budget_min       BIGINT          NOT NULL COMMENT '预算下限（分/课时）',
    budget_max       BIGINT          NOT NULL COMMENT '预算上限（分/课时）',
    time_slots       JSON            NOT NULL COMMENT '可上课时间（周位图 + 时段）',
    mode             VARCHAR(16)     NOT NULL COMMENT 'ONLINE/OFFLINE/EITHER',
    location_ref     VARCHAR(32)     NULL COMMENT '上课地点引用（LOC- 前缀；真实地址加密落 ds_pii 属 M6 后续，不落业务库明文）',
    active           TINYINT(1)      NOT NULL DEFAULT 1 COMMENT '是否当前版本',
    status           VARCHAR(16)     NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/CLOSED',
    created_at       DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at       DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_student_version (student_id, version),
    KEY idx_student_active (student_id, active),
    KEY idx_mode_status (mode, status)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '需求档案（版本化，修改插入新版本且旧版本 active=0，禁止 UPDATE 覆盖历史）';
