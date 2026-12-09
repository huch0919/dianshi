-- T006：节点式行程位置点（002 移动端，data-model §2）
-- 替代「持续后台轨迹」的采集模型：一次上报一行，只追加不修改。
-- 与 safety_event 同构三条规则：BEFORE DELETE 触发器禁止物理删除、
-- 坐标保留 90 天后仅清理、保留期与访问控制复用既有安全域清理任务。

CREATE TABLE IF NOT EXISTS trip_point (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    point_no     VARCHAR(32)     NOT NULL COMMENT '位置点编号（TP+时间戳+随机段）',
    lesson_no    VARCHAR(32)     NOT NULL COMMENT '关联课次（与 safety_event.lesson_no 同域）',
    point_type   VARCHAR(16)     NOT NULL COMMENT 'DEPART/ARRIVE/MANUAL（枚举白名单，应用层校验）',
    latitude     DECIMAL(10, 7)  NULL COMMENT '纬度（WGS-84；90 天后仅清理坐标，元数据保留）',
    longitude    DECIMAL(10, 7)  NULL COMMENT '经度（90 天后仅清理坐标，元数据保留）',
    accuracy_m   INT UNSIGNED    NULL COMMENT '定位精度（米），客户端上报，可空',
    source       VARCHAR(16)     NOT NULL DEFAULT 'DEVICE' COMMENT 'DEVICE/MANUAL_CONFIRM（无定位来源不走本表）',
    recorded_at  DATETIME(3)     NOT NULL COMMENT '客户端采集时间（UTC，限课次预约时段±2h）',
    created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '服务端落库时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_point_no (point_no),
    KEY idx_lesson_time (lesson_no, recorded_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '节点式行程位置点（教师写、家长+运营读，不可删除）';

CREATE TRIGGER trip_point_no_delete
    BEFORE DELETE
    ON trip_point
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'trip_point is append-only';
