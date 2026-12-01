CREATE TABLE IF NOT EXISTS teacher (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT COMMENT '主键',
    teacher_no       VARCHAR(32)      NOT NULL COMMENT '业务编号',
    account_id       BIGINT UNSIGNED  NOT NULL COMMENT '关联 identity 账户',
    display_name     VARCHAR(64)      NOT NULL COMMENT '展示名（非真实姓名）',
    real_name_ref    VARCHAR(32)      NOT NULL COMMENT '指向 pii_person.person_ref',
    subject_codes    JSON             NOT NULL DEFAULT (JSON_ARRAY()) COMMENT '可授科目编码数组',
    grade_band       VARCHAR(16)      NOT NULL COMMENT '学段：PRIMARY/JUNIOR/SENIOR/ADULT',
    style_tags       JSON             NOT NULL DEFAULT (JSON_ARRAY()) COMMENT '授课风格标签数组',
    teach_years      TINYINT UNSIGNED NOT NULL COMMENT '教龄',
    verify_status    VARCHAR(16)      NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REJECTED/EXPIRED',
    verify_at        DATETIME(3)      NULL COMMENT '审核通过时间（UTC）',
    cert_expire_at   DATE             NULL COMMENT '资质到期日',
    price_per_lesson BIGINT           NOT NULL COMMENT '单节课时单价（分）',
    online_enabled   TINYINT(1)       NOT NULL DEFAULT 0 COMMENT '是否可线上',
    radius_m         INT UNSIGNED     NULL COMMENT '线下授课半径（米）',
    base_location    POINT SRID 4326  NULL COMMENT '授课基准点（与 ES 同步），Point(x=经度, y=纬度)，空间检索由 ES 承载',
    credit_score     INT              NOT NULL DEFAULT 600 COMMENT '当前信用分（快照冗余，权威值在 credit_snapshot）',
    fee_tier         VARCHAR(8)       NOT NULL DEFAULT 'T1' COMMENT '费率档位 T1/T2/T3',
    availability     JSON             NOT NULL DEFAULT (JSON_ARRAY()) COMMENT '可授课时段（周维度位图 + 例外日期）',
    status           VARCHAR(16)      NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DOWNWEIGHT/FROZEN/REMOVED',
    created_at       DATETIME(3)      NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at       DATETIME(3)      NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version          BIGINT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_teacher_no (teacher_no),
    UNIQUE KEY uk_account (account_id),
    KEY idx_verify_status_expire (verify_status, cert_expire_at),
    KEY idx_status_tier (status, fee_tier)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '教师档案';

-- 教师入驻申请（data-model 未单列，由本迁移补充）
CREATE TABLE IF NOT EXISTS application_record (
    id             BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT COMMENT '主键',
    application_no VARCHAR(32)      NOT NULL COMMENT '申请业务编号',
    account_id     BIGINT UNSIGNED  NOT NULL COMMENT '申请人账户',
    teacher_no     VARCHAR(32)      NULL COMMENT '审核通过后生成的教师业务编号',
    education      VARCHAR(100)     NULL COMMENT '学历/院校专业',
    teach_years    TINYINT UNSIGNED NULL COMMENT '教龄',
    certificates   JSON             NULL COMMENT '资质材料数组（证书类型/编号/图片引用等）',
    real_name_ref  VARCHAR(32)      NULL COMMENT '指向 pii_person.person_ref',
    status         VARCHAR(16)      NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/REJECTED/EXPIRED',
    reject_reasons JSON             NULL COMMENT '驳回原因数组',
    submitted_at   DATETIME(3)      NOT NULL COMMENT '提交时间（UTC）',
    reviewed_at    DATETIME(3)      NULL COMMENT '审核时间（UTC）',
    reviewed_by    BIGINT UNSIGNED  NULL COMMENT '审核人账户',
    created_at     DATETIME(3)      NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at     DATETIME(3)      NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version        BIGINT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_application_no (application_no),
    KEY idx_account (account_id),
    KEY idx_status (status)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '教师入驻申请';
