CREATE TABLE IF NOT EXISTS match_result (
    id                BIGINT UNSIGNED  NOT NULL AUTO_INCREMENT COMMENT '主键',
    match_no          VARCHAR(32)      NOT NULL COMMENT '业务编号（每次匹配一条链，多行候选共享；行级唯一性由 uk_match_teacher 承载，故不设 match_no 唯一索引）',
    demand_id         BIGINT UNSIGNED  NOT NULL COMMENT '需求版本行 id（demand_profile.id）',
    demand_version    INT UNSIGNED     NOT NULL COMMENT '冗余需求版本号，便于复现',
    teacher_id        BIGINT UNSIGNED  NOT NULL COMMENT '候选教师（teacher.id）',
    rank_no           TINYINT UNSIGNED NOT NULL COMMENT '展示位次 1..5',
    total_score       INT              NOT NULL COMMENT '总分（0–10000，避免浮点；Σ reasons[].contribution = total_score）',
    credit_score_used INT              NOT NULL COMMENT '打分时取用的信用分快照值，写后不可改（与 weights_version 共同构成可复现的排序证据）',
    reasons           JSON             NOT NULL COMMENT '六项特征理由 [{feature_code, feature_label, weight_bps, contribution, evidence, cold_start}]，缺项视为契约违规',
    cold_start        TINYINT(1)       NOT NULL DEFAULT 0 COMMENT '是否触发降级规则（M2 暂无履约数据，SIMILAR_EFFECT 取中性分）',
    weights_version   VARCHAR(16)      NOT NULL COMMENT '权重配置版本（W1），写后不可改',
    status            VARCHAR(16)      NOT NULL DEFAULT 'SHOWN' COMMENT 'SHOWN/INQUIRED/ACCEPTED/EXPIRED',
    created_at        DATETIME(3)      NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at        DATETIME(3)      NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version           BIGINT           NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_match_teacher (match_no, teacher_id),
    KEY idx_demand_created (demand_id, created_at),
    KEY idx_teacher_status (teacher_id, status)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '匹配结果与理由（可解释，六特征齐全，排序不可售卖：无任何付费字段）';
