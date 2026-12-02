-- T044/T045/T047/T050/T109：试课、课时包订单与试课三方评价（M3 booking）
-- 风格沿用 V4/V7/V8：InnoDB + utf8mb4_0900_ai_ci，DATETIME(3) 统一 UTC 语义，version 乐观锁。
-- order 为 MySQL 保留字，建表与查询一律反引号引用。

CREATE TABLE IF NOT EXISTS trial_lesson (
    id               BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT COMMENT '主键',
    trial_no         VARCHAR(32)      NOT NULL COMMENT '试课业务编号',
    student_id       BIGINT UNSIGNED  NOT NULL COMMENT '学生档案 id（student_profile.id）',
    teacher_id       BIGINT UNSIGNED  NOT NULL COMMENT '教师 id（teacher.id）',
    match_no         VARCHAR(32)      NULL COMMENT '来源匹配结果（match_result.match_no）',
    scheduled_start  DATETIME(3)      NOT NULL COMMENT '试课开始时间（UTC）',
    scheduled_end    DATETIME(3)      NOT NULL COMMENT '试课结束时间（UTC）',
    mode             VARCHAR(16)      NOT NULL COMMENT 'ONLINE/OFFLINE',
    price            BIGINT           NOT NULL COMMENT '试课明码低价（分）＝ 教师单价 × 试课折扣',
    status           VARCHAR(16)      NOT NULL DEFAULT 'BOOKED' COMMENT 'BOOKED/STARTED/COMPLETED/CANCELED/NO_SHOW_TEACHER/NO_SHOW_GUARDIAN/REFUNDED',
    discount_used    TINYINT(1)       NOT NULL DEFAULT 1 COMMENT '该教师试课优惠是否已用（uk_student_teacher_discount 保证同一师生仅享一次低价）',
    no_show_party    VARCHAR(12)      NULL COMMENT '爽约责任方 NONE/GUARDIAN/TEACHER/PLATFORM（data-model §5 未定义该列，属 M3 补充；正课爽约走 §7 lesson）',
    no_show_at       DATETIME(3)      NULL COMMENT '爽约事实认定时间（UTC，data-model §5 未定义该列，属 M3 补充）',
    refund_ratio_bps INT              NULL COMMENT '认定的退款比例 0/5000/10000（data-model §5 未定义该列，属 M3 补充；仅爽约/取消场景写入）',
    created_at       DATETIME(3)      NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at       DATETIME(3)      NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version          BIGINT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_trial_no (trial_no),
    UNIQUE KEY uk_student_teacher_discount (student_id, teacher_id, discount_used),
    KEY idx_teacher_time (teacher_id, scheduled_start),
    CONSTRAINT ck_trial_refund_ratio CHECK (refund_ratio_bps IN (0, 5000, 10000) OR refund_ratio_bps IS NULL)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '试课（同一师生仅享一次明码低价，档期冲突走 idx_teacher_time）';

-- order 是 MySQL 保留字，必须反引号引用
CREATE TABLE IF NOT EXISTS `order` (
    id                  BIGINT UNSIGNED    NOT NULL AUTO_INCREMENT COMMENT '主键',
    order_no            VARCHAR(32)        NOT NULL COMMENT '订单业务编号（幂等键组成部分）',
    guardian_account_id BIGINT UNSIGNED    NOT NULL COMMENT '家长账户（identity 账户）',
    student_id          BIGINT UNSIGNED    NOT NULL COMMENT '学生档案 id',
    teacher_id          BIGINT UNSIGNED    NOT NULL COMMENT '教师 id（teacher.id）',
    package_lessons     SMALLINT UNSIGNED  NOT NULL COMMENT '总课时数 1..200',
    unit_price          BIGINT             NOT NULL COMMENT '下单时锁定的单价快照（分），教师改价不回溯',
    total_amount        BIGINT             NOT NULL COMMENT '总额 = package_lessons × unit_price',
    platform_fee_bps    INT                NOT NULL COMMENT '平台服务费基点（下单时按档位锁定，CHECK 800..1200）',
    fee_tier            VARCHAR(8)         NOT NULL COMMENT '下单时锁定的费率档位 T1/T2/T3（不随积分变化回溯）',
    status              VARCHAR(24)        NOT NULL DEFAULT 'CREATED' COMMENT 'CREATED/PAID/IN_ESCROW/PARTIALLY_CONSUMED/COMPLETED/REFUNDING/REFUNDED/CLOSED（状态由 booking 依据 settlement 事件推进，settlement 不写本表）',
    paid_at             DATETIME(3)        NULL COMMENT '支付时间（UTC）',
    escrow_txn_no       VARCHAR(64)        NULL COMMENT '托管流水号（外部）',
    closed_reason       VARCHAR(64)        NULL COMMENT '关闭原因（仅运营风控关闭时写入，留痕）',
    created_at          DATETIME(3)        NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at          DATETIME(3)        NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version             BIGINT             NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_order_no (order_no),
    KEY idx_guardian_status (guardian_account_id, status),
    KEY idx_teacher_status_time (teacher_id, status, created_at),
    KEY idx_escrow (escrow_txn_no),
    CONSTRAINT ck_order_fee_bps CHECK (platform_fee_bps BETWEEN 800 AND 1200)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '课时包订单（unit_price/fee_tier 为成交快照，写后不回溯）';

-- 试课三方评价（家长/学生/教师各一条，uk_trial_reviewer 承载；data-model 未定义该表，属 M3 补充）
CREATE TABLE IF NOT EXISTS trial_review (
    id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    review_no           VARCHAR(32)     NOT NULL COMMENT '评价业务编号',
    trial_no            VARCHAR(32)     NOT NULL COMMENT '试课业务编号（trial_lesson.trial_no）',
    reviewer_role       VARCHAR(16)     NOT NULL COMMENT '评价方 GUARDIAN/STUDENT/TEACHER',
    reviewer_account_id BIGINT UNSIGNED NOT NULL COMMENT '评价人账户（AuditContext 当前账号）',
    scores              JSON            NOT NULL COMMENT '四维评分 {clarity,patience,effectiveness,punctuality}，各 1..5',
    content             VARCHAR(1000)   NULL COMMENT '文字评价',
    proxy_flag          TINYINT(1)      NOT NULL DEFAULT 0 COMMENT '学生 <12 岁由家长代评标记（data-model 未定义，属 M3 补充）',
    created_at          DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at          DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version             BIGINT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_trial_reviewer (trial_no, reviewer_role),
    KEY idx_trial (trial_no)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '试课三方评价（任一方缺失不影响其他方可见）';
