-- T076：安全事件（求助/打卡留痕，data-model §7 安全域）
-- 求助记录不可物理删除（BEFORE DELETE 触发器），90 天后仅清理坐标，事件摘要保留。

CREATE TABLE IF NOT EXISTS safety_event (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    sos_no       VARCHAR(32)     NOT NULL COMMENT '求助单号（打卡记录用 CK 前缀）',
    lesson_no    VARCHAR(32)     NOT NULL COMMENT '课次业务编号',
    event_type   VARCHAR(16)     NOT NULL COMMENT 'SOS/CHECKIN',
    status       VARCHAR(16)     NOT NULL DEFAULT 'TRIGGERED' COMMENT 'TRIGGERED/NOTIFIED/HANDLING/CLOSED',
    summary      VARCHAR(512)    NOT NULL COMMENT '事件摘要（保留期后仍保留）',
    latitude     DECIMAL(10, 7)  NULL COMMENT '触发坐标纬度（90 天后清理）',
    longitude    DECIMAL(10, 7)  NULL COMMENT '触发坐标经度（90 天后清理）',
    triggered_at DATETIME(3)     NOT NULL COMMENT '触发时间（UTC）',
    created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '入库时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_sos_no (sos_no),
    KEY idx_lesson_time (lesson_no, triggered_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '安全事件（求助/打卡），不可删除';

CREATE TRIGGER safety_event_no_delete
    BEFORE DELETE
    ON safety_event
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'safety_event is append-only';
