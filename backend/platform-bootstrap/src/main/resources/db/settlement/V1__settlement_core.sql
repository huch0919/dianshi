-- T048/T099/T049：settlement 资金库核心表（ds_settlement）。
-- 风格对齐 domain V4：utf8mb4_0900_ai_ci、DATETIME(3)（UTC 字面量）、列注释。

-- escrow_account：data-model §12 + expected_total_cents 补充列。
-- expected_total_cents 为 data-model §12 未定义的补充列：booking 经 SettlementPort 建账写入，
-- 供托管回调金额一致性校验（T099：amountCents != expected_total_cents 时不入账）。
CREATE TABLE IF NOT EXISTS escrow_account (
    id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    order_no             VARCHAR(32)     NOT NULL COMMENT '业务订单号',
    expected_total_cents BIGINT          NOT NULL COMMENT 'booking 经 SettlementPort 建账写入的期望总额（分），供回调金额一致性校验；data-model §12 未定义属补充',
    total_in             BIGINT          NOT NULL DEFAULT 0 COMMENT '累计入账（分），仅由 escrow_callback DEPOSIT+SUCCESS 回调推进',
    total_settled        BIGINT          NOT NULL DEFAULT 0 COMMENT '累计结算（分）',
    total_refunded       BIGINT          NOT NULL DEFAULT 0 COMMENT '累计退款（分）',
    balance              BIGINT          NOT NULL DEFAULT 0 COMMENT '当前余额（分）',
    status               VARCHAR(16)     NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/FROZEN/CLOSED',
    created_at           DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at           DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version              BIGINT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_order_no (order_no),
    CONSTRAINT chk_escrow_balance CHECK (balance >= 0 AND balance = total_in - total_settled - total_refunded)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '托管账户（订单维度）';

-- settlement_ledger：data-model §8 全列。
-- 平台账户不得出现 ESCROW_IN 入账：party=ESCROW 才允许 entry_type=ESCROW_IN，
-- 由对账任务与数据库账号权限双重限制（数据库层面以列注释约定）。
CREATE TABLE IF NOT EXISTS settlement_ledger (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    ledger_no       VARCHAR(32)     NOT NULL COMMENT '台账业务编号',
    order_no        VARCHAR(32)     NOT NULL COMMENT '业务订单号',
    lesson_no       VARCHAR(32)     NULL COMMENT '课次级流水',
    entry_type      VARCHAR(24)     NOT NULL COMMENT 'ESCROW_IN/LESSON_SETTLE/PLATFORM_FEE/REFUND_OUT/ADJUST',
    direction       TINYINT         NOT NULL COMMENT '1 入 / -1 出',
    amount          BIGINT          NOT NULL COMMENT '金额（分，恒正）',
    fee_bps         INT             NULL COMMENT '本笔费率（bps）',
    party           VARCHAR(16)     NOT NULL COMMENT 'GUARDIAN/TEACHER/PLATFORM/ESCROW；平台账户不得出现 ESCROW_IN 入账，party=ESCROW 才允许 ESCROW_IN（对账任务与数据库账号权限双重限制）',
    external_txn_no VARCHAR(64)     NULL COMMENT '托管方流水',
    idem_key        VARCHAR(96)     NOT NULL COMMENT '幂等键 orderNo:action[:lessonNo]',
    occurred_at     DATETIME(3)     NOT NULL COMMENT '记账时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ledger_no (ledger_no),
    UNIQUE KEY uk_idem (idem_key),
    UNIQUE KEY uk_lesson_entry (lesson_no, entry_type),
    KEY idx_order_time (order_no, occurred_at),
    KEY idx_type_time (entry_type, occurred_at),
    CONSTRAINT chk_ledger_amount CHECK (amount > 0)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '资金台账';

-- escrow_callback：data-model §12，托管回调原文（append-only）。
CREATE TABLE IF NOT EXISTS escrow_callback (
    id             BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    escrow_txn_no  VARCHAR(64)     NOT NULL COMMENT '托管方流水号，幂等键',
    order_no       VARCHAR(32)     NOT NULL COMMENT '业务订单号',
    event_type     VARCHAR(16)     NOT NULL COMMENT 'DEPOSIT/REFUND，必须与回调路径一致',
    status         VARCHAR(16)     NOT NULL COMMENT 'SUCCESS/FAILED',
    amount_cents   BIGINT          NOT NULL COMMENT '金额（分）',
    currency       VARCHAR(8)      NOT NULL COMMENT '币种，当前仅 CNY',
    occurred_at    DATETIME(3)     NOT NULL COMMENT '托管方事件时间（UTC）',
    payload        JSON            NOT NULL COMMENT '回调原文 JSON，供重放与对账',
    payload_digest CHAR(64)        NOT NULL COMMENT 'payload SHA-256 摘要（hex）',
    signature_ok   TINYINT(1)      NOT NULL DEFAULT 0 COMMENT '签名校验是否通过（1=通过）',
    process_status VARCHAR(16)     NOT NULL DEFAULT 'RECEIVED' COMMENT 'RECEIVED/APPLIED/FAILED/RETRYING',
    received_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '接收时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_escrow_txn (escrow_txn_no, event_type),
    KEY idx_order (order_no),
    KEY idx_process (process_status, received_at)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '托管回调原文（重复推送不落第二条，仅更新 process_status）';

-- refund_record：data-model §12 + order_no/trial_no 放宽。
-- data-model §12 中 order_no NOT NULL 属放宽：试课退款无订单，二者至少一个非空（CHECK 兜底），
-- trial_no 为本迁移补充列。
CREATE TABLE IF NOT EXISTS refund_record (
    id                BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
    refund_no         VARCHAR(32)     NOT NULL COMMENT '退款单业务编号',
    order_no          VARCHAR(32)     NULL COMMENT '业务订单号（试课退款无订单，与 trial_no 至少一个非空；data-model §12 order_no NOT NULL 属放宽，记录缺口）',
    trial_no          VARCHAR(32)     NULL COMMENT '试课编号（试课退款场景，data-model §12 未定义属补充）',
    lesson_no         VARCHAR(32)     NULL COMMENT '课次级退款',
    amount            BIGINT          NOT NULL COMMENT '退款金额（分）',
    reason_code       VARCHAR(32)     NOT NULL COMMENT '退款原因码，如 TRIAL_UNSATISFIED',
    status            VARCHAR(16)     NOT NULL DEFAULT 'CREATED' COMMENT 'CREATED/PROCESSING/DONE/FAILED',
    external_refund_no VARCHAR(64)    NULL COMMENT '托管方退款流水（escrowTxnNo）',
    idem_key          VARCHAR(96)     NOT NULL COMMENT '幂等键，试课退款为 trialNo:refund',
    retry_count       INT             NOT NULL DEFAULT 0 COMMENT '失败重试次数',
    next_retry_at     DATETIME(3)     NULL COMMENT '下次自动重试时间（UTC）',
    fail_code         VARCHAR(32)     NULL COMMENT '失败原因码（FAILED 时必填）',
    manual_required   TINYINT(1)      NOT NULL DEFAULT 0 COMMENT '连续失败达阈值（默认 3 次）后转人工',
    ops_case_no       VARCHAR(32)     NULL COMMENT '关联运营工单 case_no',
    created_at        DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    updated_at        DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间（UTC）',
    version           BIGINT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本',
    PRIMARY KEY (id),
    UNIQUE KEY uk_refund_no (refund_no),
    UNIQUE KEY uk_idem (idem_key),
    KEY idx_order (order_no),
    KEY idx_trial (trial_no),
    KEY idx_retry (status, next_retry_at),
    KEY idx_manual (manual_required, status),
    CONSTRAINT chk_refund_party CHECK (order_no IS NOT NULL OR trial_no IS NOT NULL)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT = '退款单';
