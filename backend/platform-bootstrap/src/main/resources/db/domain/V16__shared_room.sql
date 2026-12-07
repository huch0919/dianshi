-- T077：补齐共享教室数据模型（shared_room、shared_room_booking，data-model §7.1）
-- 说明：任务原始路径为 V6__shared_room.sql，但 V6 已被 V6__credential.sql 占用（迁移重号修复），
-- 故按当前迁移序列顺延为 V16；V12 曾以 room/room_booking 临时建表，本迁移统一更名为任务要求的
-- shared_room / shared_room_booking，并补 uk_room_slot (room_id, start_at)（同教室同时段互斥）。

RENAME TABLE room TO shared_room,
             room_booking TO shared_room_booking;

ALTER TABLE shared_room COMMENT = '共享教室（线下）';

ALTER TABLE shared_room_booking DROP CHECK ck_room_booking_time;

ALTER TABLE shared_room_booking
    CHANGE COLUMN booking_start start_at DATETIME(3) NOT NULL COMMENT '预约开始时间（UTC）',
    CHANGE COLUMN booking_end end_at DATETIME(3) NOT NULL COMMENT '预约结束时间（UTC）';

ALTER TABLE shared_room_booking
    ADD CONSTRAINT ck_shared_room_booking_time CHECK (start_at < end_at),
    ADD UNIQUE KEY uk_room_slot (room_id, start_at);

ALTER TABLE shared_room_booking COMMENT = '教室预约（同教室同时段互斥，uk_room_slot 兜底）';
