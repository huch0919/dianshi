-- T053/T056/T057/T059：课次与消课确认（M4 booking 履约侧）
-- 风格沿用 V4/V9：InnoDB + utf8mb4_0900_ai_ci，DATETIME(3) 统一 UTC 语义，version 乐观锁。
-- 全列按 data-model §7 lesson：状态机白名单见 booking LessonStates
-- （SETTLED 仅由 SettlementCompleted 事件推进，CANCELED 为终态，禁止 CANCELED→SETTLED）。

CREATE TABLE IF NOT EXISTS lesson (
    id                 BIGINT UNSIGNED    NOT NULL AUTO_INCREMENT COMMENT '主键',
    lesson_no          VARCHAR(32)        NOT NULL COMMENT '课次业务编号',
    order_no           VARCHAR(32)        NOT NULL COMMENT '所属订单（`order`.order_no）',
    seq_no             SMALLINT UNSIGNED  NOT NULL COMMENT '第几节（1..package_lessons）',
    teacher_id         BIGINT UNSIGNED    NOT NULL COMMENT '教师 id（teacher.id）',
    student_id         BIGINT UNSIGNED    NOT NULL COMMENT '学生档案 id（student_profile.id）',
    room_id            BIGINT UNSIGNED    NULL COMMENT '共享教室（线下）',
    scheduled_start    DATETIME(3)        NOT NULL COMMENT '计划开始时间（UTC）',
    scheduled_end      DATETIME(3)        NOT NULL COMMENT '计划结束时间（UTC）',
    mode               VARCHAR(16)        NOT NULL COMMENT 'ONLINE/OFFLINE',
    teacher_checkin_at DATETIME(3)        NULL COMMENT '教师打卡（UTC）',
    confirm_deadline   DATETIME(3)        NOT NULL COMMENT '确认截止：课后 +48h（排课按 scheduled_end、完课按 finished_at 重算）',
    confirmed_at       DATETIME(3)        NULL COMMENT '家长确认时间（UTC）',
    status             VARCHAR(24)        NOT NULL DEFAULT 'SCHEDULED' COMMENT 'SCHEDULED/STARTED/FINISHED/PENDING_CONFIRM/CONFIRMED/PENDING_ARBITRATION/SETTLED/CANCELED（状态归 booking 所有，SETTLED 仅由 SettlementCompleted 事件推进）',
    no_show_party      VARCHAR(12)        NULL COMMENT '爽约责任方 NONE/GUARDIAN/TEACHER/PLATFORM（试课与正课均适用）',
    no_show_at         DATETIME(3)        NULL COMMENT '爽约事实认定时间（UTC）',
    refund_ratio_bps   SMALLINT UNSIGNED  NULL COMMENT '认定的退款比例 10000 全退 / 5000 半退 / 0 不退，仅爽约或争议场景写入',
    created_at         DATETIME(3)        NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at         DATETIME(3)        NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version            BIGINT             NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_lesson_no (lesson_no),
    KEY idx_order (order_no),
    KEY idx_teacher_time (teacher_id, scheduled_start),
    KEY idx_status_deadline (status, confirm_deadline),
    CONSTRAINT ck_lesson_refund_ratio CHECK (refund_ratio_bps IN (0, 5000, 10000) OR refund_ratio_bps IS NULL)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '课次与消课确认（T059 超时扫描走 idx_status_deadline，教师排期走 idx_teacher_time）';
