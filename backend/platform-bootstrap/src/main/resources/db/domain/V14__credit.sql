-- T070：积分事件（append-only）与积分快照（data-model §10）
-- 任意时点分值 = 最近快照 + 其后事件 delta 之和；credit_event 不可 UPDATE/DELETE（触发器兜底）。
-- 两表均无任何金额字段（宪法 VI 积分不可变现）。

CREATE TABLE IF NOT EXISTS credit_event (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    event_no    VARCHAR(32)     NOT NULL COMMENT '事件业务编号',
    teacher_id  BIGINT UNSIGNED NOT NULL COMMENT '教师 id（teacher.id）',
    event_type  VARCHAR(24)     NOT NULL COMMENT 'LESSON_DONE/RENEWAL/REVIEW_GOOD/REVIEW_BAD/NO_SHOW/COMPLAINT/ADJUST',
    source_no   VARCHAR(32)     NOT NULL COMMENT '来源单据号（课次/订单/评价/仲裁）',
    delta       INT             NOT NULL COMMENT '分值变化（可负）',
    occurred_at DATETIME(3)     NOT NULL COMMENT '事实发生时间（回放基准，UTC）',
    created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '入库时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_event_no (event_no),
    UNIQUE KEY uk_source_type (source_no, event_type),
    KEY idx_teacher_time (teacher_id, occurred_at),
    CONSTRAINT ck_credit_event_type CHECK (event_type IN
        ('LESSON_DONE', 'RENEWAL', 'REVIEW_GOOD', 'REVIEW_BAD', 'NO_SHOW', 'COMPLAINT', 'ADJUST'))
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '积分事件，append-only';

CREATE TRIGGER credit_event_no_update
    BEFORE UPDATE
    ON credit_event
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'credit_event is append-only';

CREATE TRIGGER credit_event_no_delete
    BEFORE DELETE
    ON credit_event
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'credit_event is append-only';

CREATE TABLE IF NOT EXISTS credit_snapshot (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    teacher_id     BIGINT UNSIGNED NOT NULL COMMENT '教师 id（teacher.id）',
    snapshot_at    DATETIME(3)     NOT NULL COMMENT '快照时间（周期生成，次月 1 日 00:00:00Z）',
    score          INT             NOT NULL COMMENT '该时点分值',
    exposure_quota INT             NOT NULL COMMENT '曝光配额',
    priority_level TINYINT UNSIGNED NOT NULL COMMENT '派单优先级 1（最高）–3（最低）',
    fee_tier       VARCHAR(8)      NOT NULL COMMENT '费率档位 T1/T2/T3',
    last_event_id  BIGINT UNSIGNED NULL COMMENT '已聚合到的事件 id',
    created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '生成时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_teacher_snapshot (teacher_id, snapshot_at),
    KEY idx_snapshot_time (snapshot_at),
    CONSTRAINT ck_credit_snapshot_score CHECK (score >= 0),
    CONSTRAINT ck_credit_snapshot_priority CHECK (priority_level BETWEEN 1 AND 3),
    CONSTRAINT ck_credit_snapshot_tier CHECK (fee_tier IN ('T1', 'T2', 'T3'))
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '积分快照（权威值；teacher.credit_score 为冗余）';
