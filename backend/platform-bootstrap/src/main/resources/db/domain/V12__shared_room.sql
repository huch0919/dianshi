-- T075（M6）：共享教室（线下）+ 教室预约（T012 依赖补齐，data-model §6/§7）
-- 风格沿用 V10：InnoDB + utf8mb4_0900_ai_ci，DATETIME(3) 统一 UTC 语义，version 乐观锁。
-- lesson.room_id 外键引用 room.id（V6 先建 room，V10 后建 lesson，依赖顺序成立）。

CREATE TABLE IF NOT EXISTS room (
    id           BIGINT UNSIGNED   NOT NULL AUTO_INCREMENT COMMENT '主键',
    room_no      VARCHAR(32)       NOT NULL COMMENT '教室业务编号',
    name         VARCHAR(64)       NOT NULL COMMENT '教室名称',
    address      VARCHAR(256)      NOT NULL COMMENT '教室地址',
    capacity     SMALLINT UNSIGNED NOT NULL DEFAULT 1 COMMENT '容纳人数',
    status       VARCHAR(16)       NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/DISABLED',
    created_at   DATETIME(3)       NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at   DATETIME(3)       NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version      BIGINT            NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_room_no (room_no),
    KEY idx_status (status)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '共享教室（线下）';

CREATE TABLE IF NOT EXISTS room_booking (
    id            BIGINT UNSIGNED   NOT NULL AUTO_INCREMENT COMMENT '主键',
    booking_no    VARCHAR(32)       NOT NULL COMMENT '预约业务编号',
    room_id       BIGINT UNSIGNED   NOT NULL COMMENT '教室 id（room.id）',
    lesson_no     VARCHAR(32)       NOT NULL COMMENT '课次业务编号（lesson.lesson_no）',
    booking_start DATETIME(3)       NOT NULL COMMENT '预约开始时间（UTC）',
    booking_end   DATETIME(3)       NOT NULL COMMENT '预约结束时间（UTC）',
    status        VARCHAR(16)       NOT NULL DEFAULT 'BOOKED' COMMENT 'BOOKED/CANCELED',
    created_at    DATETIME(3)       NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at    DATETIME(3)       NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version       BIGINT            NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_booking_no (booking_no),
    UNIQUE KEY uk_lesson_booking (lesson_no),
    KEY idx_room_time (room_id, booking_start, booking_end),
    CONSTRAINT fk_room_booking_room FOREIGN KEY (room_id) REFERENCES room (id),
    CONSTRAINT ck_room_booking_time CHECK (booking_start < booking_end)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '教室预约（同教室同时段互斥，T012 依赖补齐）';
