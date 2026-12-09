-- T074：科目入口可见性兜底开关（R2 被拒时的运营兜底，FR-036/FR-120）
-- 按 科目 × 学段 × 地区 控制家长端科目入口是否展示；运营在 Web 运营端即时切换，无需改代码发版。
-- 空字符串代表「不限」：MySQL 唯一键对 NULL 不去重，因此统一用 '' 表示全范围。
-- 匹配优先级：地区+学段 > 仅学段/仅地区 > 全局；同科目取最具体的一条规则。

CREATE TABLE IF NOT EXISTS subject_visibility (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    subject_code VARCHAR(32)     NOT NULL COMMENT '科目码（与需求档案 weakSubjects 同口径）',
    grade_band   VARCHAR(16)     NOT NULL DEFAULT '' COMMENT '学段 PRIMARY/JUNIOR/SENIOR/ADULT，空=不限',
    region       VARCHAR(64)     NOT NULL DEFAULT '' COMMENT '地区码，空=不限',
    visible      TINYINT         NOT NULL DEFAULT 1 COMMENT '1 展示 / 0 隐藏',
    updated_by   BIGINT          NULL COMMENT '最后操作账号（运营）',
    updated_at   DATETIME(3)     NOT NULL COMMENT '更新时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_subject_scope (subject_code, grade_band, region)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '科目入口可见性兜底开关（按科目/学段/地区）';
