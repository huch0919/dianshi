# Data Model: 点师平台基线

**Feature**: `001-baseline-platform-spec` | **Date**: 2026-11-27

**约定**：
- 金额字段统一 `BIGINT`，单位「分」；费率字段统一 `INT`，单位「基点 bps」（1000 = 10.00%）。
- 时间统一 `DATETIME(3)` 存 UTC；业务展示按用户时区转换。
- 主键统一 `BIGINT UNSIGNED AUTO_INCREMENT`，对外暴露 `VARCHAR(32)` 业务编号（`*_no`）。
- 所有表含 `created_at`、`updated_at`、`version`（乐观锁）；业务表禁止物理删除，使用 `status` 标记。
- 逻辑删除统一 `deleted_at DATETIME(3) NULL`，仅用于用户可删的自填内容（如档案字段），订单/资金/评价/积分不可删。
- 字符集 `utf8mb4`，排序规则 `utf8mb4_0900_ai_ci`。

**三库划分**：

| 库 | 表 |
|---|---|
| `ds_domain` | teacher、student_profile、demand_profile、match_result、trial_lesson、`order`、lesson、review、credit_event、credit_snapshot、dispute、idempotency_record、outbox_message、audit_log、subject_blacklist |
| `ds_settlement` | settlement_ledger、escrow_account、refund_record、reconcile_batch |
| `ds_pii` | pii_person、pii_guardian_consent、pii_device_fingerprint |

---

## 1. teacher（教师档案）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT UNSIGNED | PK | |
| teacher_no | VARCHAR(32) | UNIQUE | 业务编号 |
| account_id | BIGINT UNSIGNED | NOT NULL, UNIQUE | 关联 identity 账户 |
| display_name | VARCHAR(64) | NOT NULL | 展示名（非真实姓名） |
| real_name_ref | VARCHAR(32) | NOT NULL | 指向 `pii_person.person_ref` |
| subject_codes | JSON | NOT NULL | 可授科目编码数组，含 `k12_flag` 校验 |
| grade_band | VARCHAR(16) | NOT NULL | 学段：PRIMARY/JUNIOR/SENIOR/ADULT |
| style_tags | JSON | NOT NULL | 授课风格标签数组 |
| teach_years | TINYINT UNSIGNED | NOT NULL | 教龄 |
| verify_status | VARCHAR(16) | NOT NULL DEFAULT 'PENDING' | PENDING/APPROVED/REJECTED/EXPIRED |
| verify_at | DATETIME(3) | NULL | 审核通过时间 |
| cert_expire_at | DATE | NULL | 资质到期日 |
| price_per_lesson | BIGINT | NOT NULL | 单节课时单价（分） |
| online_enabled | TINYINT(1) | NOT NULL DEFAULT 0 | 是否可线上 |
| radius_m | INT UNSIGNED | NULL | 线下授课半径（米） |
| base_location | POINT SRID 4326 | NULL | 授课基准点（与 ES 同步） |
| credit_score | INT | NOT NULL DEFAULT 600 | 当前信用分（快照冗余，权威值在 credit_snapshot） |
| fee_tier | VARCHAR(8) | NOT NULL DEFAULT 'T1' | 费率档位 T1/T2/T3 |
| availability | JSON | NOT NULL | 可授课时段（周维度位图 + 例外日期） |
| status | VARCHAR(16) | NOT NULL DEFAULT 'ACTIVE' | ACTIVE/DOWNWEIGHT/FROZEN/REMOVED |

**索引**：
- `uk_teacher_no (teacher_no)`
- `uk_account (account_id)`
- `idx_verify_status_expire (verify_status, cert_expire_at)`：资质到期扫描
- `idx_status_tier (status, fee_tier)`：风控与档位统计
- 空间索引由 Elasticsearch 承载（MySQL 只存基准点用于核对），不用 `SPATIAL INDEX` 承担检索

---

## 2. student_profile（学生档案）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT UNSIGNED | PK | |
| student_no | VARCHAR(32) | UNIQUE | |
| guardian_account_id | BIGINT UNSIGNED | NOT NULL | 家长账户 |
| person_ref | VARCHAR(32) | NOT NULL | PII 引用，未成年人姓名/生日在 `ds_pii` |
| nickname | VARCHAR(32) | NOT NULL | 展示昵称 |
| grade_band | VARCHAR(16) | NOT NULL | 学段 |
| grade_year | VARCHAR(16) | NULL | 年级（如 G8） |
| minor_flag | TINYINT(1) | NOT NULL DEFAULT 1 | 是否未成年人 |
| consent_ref | VARCHAR(32) | NULL | 指向 `pii_guardian_consent` |
| status | VARCHAR(16) | NOT NULL DEFAULT 'ACTIVE' | ACTIVE/ARCHIVED |

**索引**：`uk_student_no`、`idx_guardian (guardian_account_id)`、`idx_minor (minor_flag)`

**未成年人规则**：`minor_flag` 由 `grade_band` 派生（PRIMARY/JUNIOR 判定为未成年），**不采集出生日期**；
`minor_flag=1` 时 `consent_ref` 必须非空且指向有效的 `pii_guardian_consent`，否则建档失败（`MINOR_CONSENT_REQUIRED`）。
契约侧对应 `DemandCreate.guardianConsent` 与 `Demand.minorFlag/consentStatus/consentRef/maskedFields`。

---

## 3. demand_profile（需求档案，含版本）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT UNSIGNED | PK | |
| demand_no | VARCHAR(32) | UNIQUE | |
| student_id | BIGINT UNSIGNED | NOT NULL | 学生 |
| version | INT UNSIGNED | NOT NULL | 档案版本号（每次修改 +1） |
| weak_subjects | JSON | NOT NULL | 薄弱科目编码数组 |
| personality_tags | JSON | NOT NULL | 性格特征标签 |
| learning_goal | VARCHAR(255) | NOT NULL | 学习目标（家长原文） |
| budget_min | BIGINT | NOT NULL | 预算下限（分/课时） |
| budget_max | BIGINT | NOT NULL | 预算上限 |
| time_slots | JSON | NOT NULL | 可上课时间（周位图 + 时段） |
| mode | VARCHAR(16) | NOT NULL | ONLINE/OFFLINE/EITHER |
| location_ref | VARCHAR(32) | NULL | 上课地点 PII 引用（线下必填） |
| active | TINYINT(1) | NOT NULL DEFAULT 1 | 是否当前版本 |
| status | VARCHAR(16) | NOT NULL DEFAULT 'ACTIVE' | ACTIVE/CLOSED |

**索引**：
- `uk_student_version (student_id, version)`
- `idx_student_active (student_id, active)`：取当前版本
- `idx_mode_status (mode, status)`：匹配召回预筛

**规则**：修改档案时插入新版本并将旧版本 `active=0`，禁止 UPDATE 覆盖历史（支撑原则 IV 的历史解释）。

---

## 4. match_result（匹配结果与理由）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT UNSIGNED | PK | |
| match_no | VARCHAR(32) | UNIQUE | |
| demand_id | BIGINT UNSIGNED | NOT NULL | 需求版本 |
| demand_version | INT UNSIGNED | NOT NULL | 冗余，便于复现 |
| teacher_id | BIGINT UNSIGNED | NOT NULL | 候选教师 |
| rank_no | TINYINT UNSIGNED | NOT NULL | 1..5 |
| total_score | INT | NOT NULL | 总分（0–10000，避免浮点） |
| credit_score_used | INT | NOT NULL | 打分时取用的信用分快照值（来自 `credit_snapshot`），复现用 |
| reasons | JSON | NOT NULL | `[{feature_code, weight_bps, contribution, evidence}]` |
| cold_start | TINYINT(1) | NOT NULL DEFAULT 0 | 是否触发降级规则 |
| weights_version | VARCHAR(16) | NOT NULL | 权重配置版本，复现用 |
| status | VARCHAR(16) | NOT NULL DEFAULT 'SHOWN' | SHOWN/INQUIRED/ACCEPTED/EXPIRED |

**索引**：
- `uk_match_teacher (match_no, teacher_id)`：同一结果内去重
- `idx_demand_created (demand_id, created_at)`：追问时取最近一次
- `idx_teacher_status (teacher_id, status)`：效果统计

**约束**：
- `SUM(reasons[].contribution) = total_score`（应用层断言 + 单测）；`reasons` 为空即视为契约违规。
- `feature_code` 白名单固定为 `SUBJECT / TIME / LOCATION / STYLE / SIMILAR_EFFECT / CREDIT`，六项必须齐全，
  缺项视为契约违规；`CREDIT` 的贡献度只能由 `credit_score_used` 与权重算出，不得读取任何付费或投放字段。
- `credit_score_used` 一经写入不可修改，与 `weights_version` 共同构成可复现的排序证据。

---

## 5. trial_lesson（试课）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT UNSIGNED | PK | |
| trial_no | VARCHAR(32) | UNIQUE | |
| student_id | BIGINT UNSIGNED | NOT NULL | |
| teacher_id | BIGINT UNSIGNED | NOT NULL | |
| match_no | VARCHAR(32) | NULL | 来源匹配结果 |
| scheduled_start | DATETIME(3) | NOT NULL | |
| scheduled_end | DATETIME(3) | NOT NULL | |
| mode | VARCHAR(16) | NOT NULL | ONLINE/OFFLINE |
| price | BIGINT | NOT NULL | 试课低价（分） |
| status | VARCHAR(16) | NOT NULL DEFAULT 'BOOKED' | BOOKED/STARTED/COMPLETED/CANCELED/NO_SHOW_TEACHER/NO_SHOW_GUARDIAN/REFUNDED |
| discount_used | TINYINT(1) | NOT NULL DEFAULT 1 | 该教师试课优惠是否已用 |

**索引**：
- `uk_trial_no`
- `uk_student_teacher_discount (student_id, teacher_id, discount_used)`：保证同一师生只享一次试课低价
- `idx_teacher_time (teacher_id, scheduled_start)`：档期冲突检查

---

## 6. order（课时包订单）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT UNSIGNED | PK | |
| order_no | VARCHAR(32) | UNIQUE | 幂等键组成部分 |
| guardian_account_id | BIGINT UNSIGNED | NOT NULL | 家长 |
| student_id | BIGINT UNSIGNED | NOT NULL | |
| teacher_id | BIGINT UNSIGNED | NOT NULL | |
| package_lessons | SMALLINT UNSIGNED | NOT NULL | 总课时数 |
| unit_price | BIGINT | NOT NULL | 单价（分） |
| total_amount | BIGINT | NOT NULL | 总额 = package_lessons × unit_price |
| platform_fee_bps | INT | NOT NULL | CHECK (platform_fee_bps BETWEEN 800 AND 1200) |
| fee_tier | VARCHAR(8) | NOT NULL | 下单时锁定的档位（不随积分变化回溯） |
| status | VARCHAR(24) | NOT NULL DEFAULT 'CREATED' | CREATED/PAID/IN_ESCROW/PARTIALLY_CONSUMED/COMPLETED/REFUNDING/REFUNDED/CLOSED |
| paid_at | DATETIME(3) | NULL | |
| escrow_txn_no | VARCHAR(64) | NULL | 托管流水号（外部） |
| closed_reason | VARCHAR(64) | NULL | |

**索引**：
- `uk_order_no`
- `idx_guardian_status (guardian_account_id, status)`
- `idx_teacher_status_time (teacher_id, status, created_at)`
- `idx_escrow (escrow_txn_no)`

**状态机**（允许迁移，其余一律拒绝；**状态由 booking 依据 settlement 事件推进，settlement 不写本表**）：

```text
CREATED → PAID → IN_ESCROW → PARTIALLY_CONSUMED → COMPLETED
                        ↘ REFUNDING → REFUNDED
任意未终态 → CLOSED（仅运营风控，留痕）
```

**状态归属**：`PAID/IN_ESCROW` 由支付与托管回调（booking）推进；`REFUNDING/REFUNDED` 由 `RefundRequested`
（booking 发起）与 `RefundCompleted/RefundFailed`（settlement 发布）驱动；`COMPLETED` 由全部课次进入终态后由 booking 计算。
settlement 侧只持有资金事实，不得持有业务状态副本。

---

## 7. lesson（课次与消课确认）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT UNSIGNED | PK | |
| lesson_no | VARCHAR(32) | UNIQUE | |
| order_no | VARCHAR(32) | NOT NULL | 所属订单 |
| seq_no | SMALLINT UNSIGNED | NOT NULL | 第几节 |
| teacher_id | BIGINT UNSIGNED | NOT NULL | |
| student_id | BIGINT UNSIGNED | NOT NULL | |
| room_id | BIGINT UNSIGNED | NULL | 共享教室（线下） |
| scheduled_start | DATETIME(3) | NOT NULL | |
| scheduled_end | DATETIME(3) | NOT NULL | |
| mode | VARCHAR(16) | NOT NULL | ONLINE/OFFLINE |
| teacher_checkin_at | DATETIME(3) | NULL | 教师打卡 |
| confirm_deadline | DATETIME(3) | NOT NULL | 课后 +48h（默认参数） |
| confirmed_at | DATETIME(3) | NULL | 家长确认时间 |
| status | VARCHAR(24) | NOT NULL DEFAULT 'SCHEDULED' | SCHEDULED/STARTED/FINISHED/PENDING_CONFIRM/CONFIRMED/PENDING_ARBITRATION/SETTLED/CANCELED |
| no_show_party | VARCHAR(12) | NULL | NONE/GUARDIAN/TEACHER/PLATFORM，爽约责任方（试课与正课均适用） |
| no_show_at | DATETIME(3) | NULL | 爽约事实认定时间 |
| refund_ratio_bps | SMALLINT UNSIGNED | NULL | 认定的退款比例（10000 全退 / 5000 半退 / 0 不退），仅爽约或争议场景写入 |

**索引**：
- `uk_lesson_no`
- `uk_order_seq (order_no, seq_no)`：同一订单课次不重复
- `idx_teacher_time (teacher_id, scheduled_start)`：排期冲突
- `idx_deadline_status (status, confirm_deadline)`：超时扫描（走仲裁）
- `idx_room_time (room_id, scheduled_start)`：教室占用唯一性辅助校验

**状态机**（状态归 booking 所有；`SETTLED` 仅由 `SettlementCompleted` 事件推进，禁止其他路径置位）：

```text
SCHEDULED → STARTED → FINISHED → PENDING_CONFIRM → CONFIRMED → SETTLED
                                       ↘ PENDING_ARBITRATION → SETTLED（裁定结算）
                                                             ↘ CANCELED（裁定退款）
SCHEDULED/STARTED → CANCELED（爽约或提前取消）
```

---

## 7.1 shared_room（共享教室）与 shared_room_booking（教室预约）

**shared_room**

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT UNSIGNED | PK | |
| room_no | VARCHAR(32) | UNIQUE | 教室业务编号 |
| name | VARCHAR(64) | NOT NULL | 教室名称 |
| address | VARCHAR(256) | NOT NULL | 教室地址 |
| capacity | SMALLINT UNSIGNED | NOT NULL DEFAULT 1 | 容纳人数 |
| status | VARCHAR(16) | NOT NULL DEFAULT 'ACTIVE' | ACTIVE/DISABLED |
| created_at / updated_at | DATETIME(3) | NOT NULL | UTC |
| version | BIGINT | NOT NULL DEFAULT 0 | 乐观锁 |

索引：`uk_room_no`、`idx_status (status)`。

**shared_room_booking**

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT UNSIGNED | PK | |
| booking_no | VARCHAR(32) | UNIQUE | 预约业务编号 |
| room_id | BIGINT UNSIGNED | NOT NULL | 教室 id（shared_room.id） |
| lesson_no | VARCHAR(32) | UNIQUE | 课次业务编号（lesson.lesson_no） |
| start_at | DATETIME(3) | NOT NULL | 预约开始时间（UTC） |
| end_at | DATETIME(3) | NOT NULL | 预约结束时间（UTC） |
| status | VARCHAR(16) | NOT NULL DEFAULT 'BOOKED' | BOOKED/CANCELED |
| created_at / updated_at | DATETIME(3) | NOT NULL | UTC |
| version | BIGINT | NOT NULL DEFAULT 0 | 乐观锁 |

索引：`uk_booking_no`、`uk_lesson_booking (lesson_no)`、`uk_room_slot (room_id, start_at)`、
`idx_room_time (room_id, start_at, end_at)`；外键 `fk_room_booking_room`；约束 `ck_shared_room_booking_time (start_at < end_at)`。

约束：同一教室同一开始时刻仅允许一条预约（`uk_room_slot` 冲突即插入失败），冲突时由
`RoomBookingService` 返回 `409` 并给出最近可用时段；取消预约置 `CANCELED`，不物理删除。

---

## 8. settlement_ledger（资金台账，`ds_settlement`）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT UNSIGNED | PK | |
| ledger_no | VARCHAR(32) | UNIQUE | |
| order_no | VARCHAR(32) | NOT NULL | |
| lesson_no | VARCHAR(32) | NULL | 课次级流水 |
| entry_type | VARCHAR(24) | NOT NULL | ESCROW_IN/LESSON_SETTLE/PLATFORM_FEE/REFUND_OUT/ADJUST |
| direction | TINYINT | NOT NULL | 1 入 / -1 出 |
| amount | BIGINT | NOT NULL | 金额（分，恒正） |
| fee_bps | INT | NULL | 本笔费率（bps） |
| party | VARCHAR(16) | NOT NULL | GUARDIAN/TEACHER/PLATFORM/ESCROW |
| external_txn_no | VARCHAR(64) | NULL | 托管方流水 |
| idem_key | VARCHAR(96) | NOT NULL | `orderNo:action[:lessonNo]` |
| occurred_at | DATETIME(3) | NOT NULL | |

**索引**：
- `uk_idem (idem_key)`：**幂等唯一约束，重复请求直接失败**
- `uk_lesson_entry (lesson_no, entry_type)`：一节一课只允许一条结算流水
- `idx_order_time (order_no, occurred_at)`
- `idx_type_time (entry_type, occurred_at)`：日对账

**约束**：`entry_type='LESSON_SETTLE'` 时 `party='TEACHER'` 且金额 = `unit_price − round(unit_price × fee_bps / 10000)`；
平台账户不得出现 `ESCROW_IN` 入账（对账任务与数据库账号权限双重限制）。

---

## 9. review（评价）

| 字段 | 类型 | 约束 | 说明 |
|---|---|---|---|
| id | BIGINT UNSIGNED | PK | |
| review_no | VARCHAR(32) | UNIQUE | |
| order_no | VARCHAR(32) | NOT NULL | |
| lesson_no | VARCHAR(32) | NOT NULL | 必须为已消课课次 |
| teacher_id | BIGINT UNSIGNED | NOT NULL | 冗余自所属课次，用于聚合 |
| reviewer_role | VARCHAR(16) | NOT NULL | GUARDIAN/STUDENT/TEACHER |
| reviewer_account_id | BIGINT UNSIGNED | NOT NULL | |
| scores | JSON | NOT NULL | 四维：clarity/patience/effectiveness/punctuality（1–5） |
| content | VARCHAR(1000) | NULL | |
| weight_bps | INT | NOT NULL DEFAULT 10000 | 防刷权重（0–10000） |
| weight_reason | VARCHAR(64) | NULL | 如 RELATED_PARTY / SAME_DEVICE / NO_FULFILLMENT |
| proxy_flag | TINYINT(1) | NOT NULL DEFAULT 0 | 家长代评标记（学生 <12 岁） |
| status | VARCHAR(16) | NOT NULL DEFAULT 'PUBLISHED' | PUBLISHED/HIDDEN/BLOCKED |

**索引**：
- `uk_order_reviewer (lesson_no, reviewer_role, reviewer_account_id)`：**一单一评**
- `idx_teacher_created (teacher_id, created_at)`：按教师聚合评分
- `idx_order (order_no)`
- `idx_status_weight (status, weight_bps)`：异常评价扫描

**说明**：为支持按教师聚合，`review` 冗余 `teacher_id` 字段（`BIGINT UNSIGNED NOT NULL`，取自所属课次）。

---

## 10. credit_snapshot（积分快照）与 credit_event（积分事件）

**credit_event（append-only）**

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT UNSIGNED PK | |
| event_no | VARCHAR(32) UNIQUE | |
| teacher_id | BIGINT UNSIGNED | |
| event_type | VARCHAR(24) | LESSON_DONE/RENEWAL/REVIEW_GOOD/REVIEW_BAD/NO_SHOW/COMPLAINT/ADJUST |
| source_no | VARCHAR(32) | 来源单据号（课次/订单/评价/仲裁） |
| delta | INT | 分值变化（可负） |
| occurred_at | DATETIME(3) | 事实发生时间（回放基准） |

索引：`uk_event_no`、`uk_source_type (source_no, event_type)`（同一事实不重复计分）、
`idx_teacher_time (teacher_id, occurred_at)`（按时间点回放）。

**credit_snapshot**

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT UNSIGNED PK | |
| teacher_id | BIGINT UNSIGNED | |
| snapshot_at | DATETIME(3) | 快照时间 |
| score | INT | 该时点分值 |
| exposure_quota | INT | 曝光配额 |
| priority_level | TINYINT | 派单优先级 |
| fee_tier | VARCHAR(8) | 费率档位 |
| last_event_id | BIGINT UNSIGNED | 已聚合到的事件 |

索引：`uk_teacher_snapshot (teacher_id, snapshot_at)`、`idx_snapshot_time (snapshot_at)`。

**规则**：任意时点分值 = 最近快照 + 其后事件 `delta` 之和；`credit_event` 不可更新/删除。

**credit_redemption（积分兑换记录，只产权益、不产资金）**

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT UNSIGNED PK | |
| redemption_no | VARCHAR(32) UNIQUE | 兑换单号 |
| teacher_id | BIGINT UNSIGNED | |
| item_type | VARCHAR(24) | **仅** EXPOSURE_QUOTA / PRIORITY_BOOST / FEE_TIER |
| cost_points | INT | 消耗分值（> 0） |
| snapshot_id | BIGINT UNSIGNED | 兑换时依据的快照（可复算余额） |
| benefit_value | VARCHAR(32) | 权益参数（配额数 / 优先级等级 / 档位码） |
| status | VARCHAR(12) | APPLIED / EXPIRED / REVOKED |
| effective_from | DATETIME(3) | 生效时间 |
| expires_at | DATETIME(3) NULL | 到期时间（FEE_TIER 为 NULL，按自然月滚动） |

索引：`uk_redemption_no`、`idx_teacher_time (teacher_id, effective_from)`、
`uk_active_item (teacher_id, item_type, status)`（同一权益同时只允许一条生效记录）。

约束：**本表无任何金额字段**；`item_type` 为固定三值白名单；兑换只写权益参数，
不得写入或触发 `settlement_ledger`；每次兑换扣减可用积分（`score − Σ已消耗`），余额不得为负。

`FEE_TIER` 语义：基准档位仍按自然月有效课时计算，兑换所得的是「在生效期内提升一档」；
仅作用于生效期内新成交订单，历史订单沿用成交时费率，生效期结束后回到基准档（不回溯）。

**规则**：任意时点分值 = 最近快照 + 其后事件 `delta` 之和；`credit_event` 不可更新/删除。

---

## 11. dispute（争议与仲裁）

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT UNSIGNED PK | |
| dispute_no | VARCHAR(32) UNIQUE | |
| order_no | VARCHAR(32) | |
| lesson_no | VARCHAR(32) NULL | 课次级争议 |
| initiator_role | VARCHAR(16) | GUARDIAN/TEACHER |
| initiator_account_id | BIGINT UNSIGNED | |
| reason_code | VARCHAR(32) | NO_SHOW/EFFECT/SAFETY/BILLING/OTHER |
| statement | VARCHAR(2000) | 发起方陈述 |
| evidence | JSON | 证据引用（图片/行程/打卡） |
| status | VARCHAR(24) | OPEN/EVIDENCE/DECIDING/DECIDED/CLOSED |
| decision | VARCHAR(24) NULL | SETTLE_TEACHER/REFUND_GUARDIAN/SPLIT/CANCEL |
| decided_by | BIGINT UNSIGNED NULL | 运营账号 |
| decide_deadline | DATETIME(3) | 发起 +7 个工作日 |
| decided_at | DATETIME(3) NULL | |

索引：`uk_dispute_no`、`idx_status_deadline (status, decide_deadline)`（超时自动退款扫描）、
`idx_order (order_no)`、`idx_initiator (initiator_account_id, created_at)`。

---

## 12. 支撑表

**idempotency_record（幂等记录）**

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT UNSIGNED PK | |
| idem_key | VARCHAR(96) | `orderNo + ':' + action (+ ':' + lessonNo)` |
| scope | VARCHAR(32) | ORDER/LESSON/SETTLE/REFUND |
| request_hash | CHAR(64) | 请求体摘要，防同键不同参 |
| result_ref | VARCHAR(64) | 首次结果引用 |
| created_at | DATETIME(3) | |

索引：`uk_idem (idem_key)`；`idx_created (created_at)`（定期归档 30 天前）。

**outbox_message（本地消息表）**：`id`、`event_type`、`aggregate_no`、`payload` JSON、
`status`（PENDING/SENT/FAILED）、`retry_count`、`next_retry_at`；索引 `idx_status_retry (status, next_retry_at)`。

**escrow_account（托管账户，`ds_settlement`）**：`id`、`order_no`、`total_in`、`total_settled`、
`total_refunded`、`balance`、`status`；`uk_order_no`。约束：`balance = total_in − total_settled − total_refunded` 且 `balance ≥ 0`。
`total_in` 只允许由 `escrow_callback` 中 `DEPOSIT + SUCCESS` 的回调推进，不接受其他写入路径。

**export_task（导出任务，`ds_default`，属 ops 编排）**：`id`、`task_no`、`subject_type`（TEACHER/GUARDIAN）、
`subject_no`、`sections` JSON（申请的域清单）、`status`（QUEUED/RUNNING/READY/EXPIRED/FAILED）、`file_ref`、
`file_digest`、`minor_masked`、`blocked_fields` JSON、`requested_at`、`finished_at`、`expires_at`、`fail_reason`；
`uk_task_no`、`idx_subject (subject_type, subject_no)`、`idx_status (status, requested_at)`。
约束：每个域的数据只能经该域的只读导出端口获取并落 `sections`，不允许 ops 直连业务库；`expires_at` 到期后文件不可下载；
`minor_masked=true` 时 `blocked_fields` 非空。

**ops_case（运营工单，`ds_default`）**：`id`、`case_no`、`type`（REFUND_COMPENSATION/DISPUTE_ESCALATION/
EXPORT_FAILURE/APPEAL）、`subject_ref`、`reason`、`status`（OPEN/PROCESSING/CLOSED）、`assignee`、
`sla_due_at`、`resolution`、`created_at`、`closed_at`；`uk_case_no`、`idx_status_sla (status, sla_due_at)`、
`idx_subject (type, subject_ref)`。约束：`type=REFUND_COMPENSATION` 时 `subject_ref` 必为 `refund_no`；
关闭必须写 `resolution`，不允许直接删除。

**escrow_callback（托管回调原文，`ds_settlement`）**：`id`、`escrow_txn_no`、`order_no`、`event_type`（DEPOSIT/REFUND）、
`status`（SUCCESS/FAILED）、`amount_cents`、`currency`、`occurred_at`、`payload` JSON、`payload_digest`、
`signature_ok`、`process_status`（RECEIVED/APPLIED/FAILED/RETRYING）、`received_at`；
`uk_escrow_txn (escrow_txn_no, event_type)`、`idx_order (order_no)`、`idx_process (process_status, received_at)`。
约束：同一 `escrow_txn_no` 重复推送只落一条，后续仅更新 `process_status` 与重试计数，不重复记账；原文保存供重放与对账。

**refund_record（`ds_settlement`）**：`refund_no`、`order_no`、`lesson_no NULL`、`amount`、`reason_code`、
`status`（CREATED/PROCESSING/DONE/FAILED）、`external_refund_no`、`idem_key`、`retry_count`、`next_retry_at`、
`fail_code`、`manual_required`、`ops_case_no`；`uk_idem`、`idx_order (order_no)`、
`idx_retry (status, next_retry_at)`（失败重试扫描）、`idx_manual (manual_required, status)`。

约束：`status=FAILED` 时必须写 `fail_code` 且 `next_retry_at` 非空（自动重试）；连续失败达到阈值（默认 3 次）
后置 `manual_required=1` 并生成 `ops_case`，**不允许静默终止**。

**reconcile_batch（`ds_settlement`）**：`batch_no`、`biz_date`、`expected_amount`、`actual_amount`、
`diff_amount`、`status`（OK/DIFF）、`detail` JSON；`uk_biz_date`。

**pii_person（`ds_pii`）**：`person_ref`、`real_name_enc` VARBINARY、`id_card_enc`、`phone_enc`、
`address_enc`、`key_version`、`minor_flag`、`created_at`；`uk_person_ref`。加密算法 AES-256-GCM，
密钥版本化以支持轮换。

**pii_guardian_consent（`ds_pii`）**：`consent_ref`、`person_ref`、`scope` JSON、`granted_at`、
`revoked_at`、`channel`；`uk_consent_ref`、`idx_person (person_ref)`。

**pii_device_fingerprint（`ds_pii`）**：`fingerprint_hash` CHAR(64)、`account_id`、`last_seen`；
`uk_fp_account (fingerprint_hash, account_id)`、`idx_fp (fingerprint_hash)`。用于评价权重与防刷。

**audit_log**：`id`、`actor_account_id`、`actor_role`、`action`、`target_no`、`before` JSON、
`after` JSON、`reason`、`created_at`；`idx_target (target_no, created_at)`、`idx_actor (actor_account_id, created_at)`。

**subject_blacklist**：`subject_code`、`subject_name`、`k12_flag`、`reason`、`effective_at`；
`uk_subject_code`。用于原则 VIII 的学科类拦截。

---

## 实体关系（简化）

```text
account(identity) 1 ── n student_profile 1 ── n demand_profile 1 ── n match_result
                                                      │
                                                      └── n trial_lesson
student_profile 1 ── n order 1 ── n lesson 1 ── n settlement_ledger（cross-db，仅 settlement 写）
lesson 1 ── n review（按 lesson 唯一约束限制重复）
teacher 1 ── n credit_event 1 ── n credit_snapshot
lesson/order 1 ── n dispute
所有实体 ── pii_ref ──► pii_person（ds_pii，仅 identity 读写）
```

## 关键校验汇总

| 校验 | 落点 |
|---|---|
| 课时费入托管、平台不可支配 | `escrow_account` 约束 + `settlement_ledger.entry_type` 白名单 + 资金库账号权限 |
| 费率区间 8%–12% | `order.platform_fee_bps` CHECK + 配置校验 |
| 结算仅由消课确认触发 | `lesson.status=CONFIRMED` 事件 + `settlement_ledger.uk_lesson_entry` |
| 状态归属单向 | `order.status`/`lesson.status` 只由 booking 写入；settlement 仅发布 `SettlementCompleted`/`RefundCompleted`/`RefundFailed`，ArchUnit 断言 settlement 不引用 booking 仓储 |
| 幂等 | `idempotency_record.uk_idem` + `settlement_ledger.uk_idem` |
| 排序不可售卖 | `match_result` 无付费字段；`weights_version` 固定；排序因子仅六项（含 `CREDIT`），`credit_score_used` 不可改 |
| 可解释 | `match_result.reasons` 非空且六项特征齐全 + 贡献度求和一致性 |
| 一单一评 | `review.uk_order_reviewer` |
| 积分不可变现 | `credit_event.event_type` 白名单；`credit_redemption.item_type` 三值白名单；两表均无金额字段；settlement 对 `credit_*` 零引用 |
| 未成年人限制 | `student_profile.minor_flag` + `pii_person.minor_flag` + 导出白名单 |
