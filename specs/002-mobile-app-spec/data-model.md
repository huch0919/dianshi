# Phase 1 Data Model: 点师移动端（微信小程序）

**Feature**: `002-mobile-app-spec` | **Date**: 2026-12-08 | **Plan**: [plan.md](./plan.md)

本特性**不修改任何基线实体**（account / student_profile / demand_profile / match_result / order /
lesson / review / safety_event / 结算台账）。仅新增 4 张表 + 1 个 Redis 键空间，全部服务于「移动渠道接入」。
（`account_phone` 见 §1.1，是 FR-121 手机号判定的前置基座——`account` 表本身保持零改动。）
库归属沿用基线：业务映射入 `ds_domain`，可识别个人信息入 `ds_pii`。

Flyway 迁移目录：`backend/platform-bootstrap/src/main/resources/db/{domain,pii}/`
（现状 domain 最新 `V22__teacher_switch.sql`、pii 最新 `V1__pii_person.sql`；下表版本号从其后顺延）。

---

## 1. wechat_binding（新增，`ds_domain`，迁移 `V23__wechat_binding.sql`）

微信身份与平台账号的绑定关系。**唯一性约束是本表的核心价值**，直接实现 FR-101/FR-102。

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | BIGINT UNSIGNED | PK, auto | 主键 |
| `binding_no` | VARCHAR(32) | NOT NULL, `uk_binding_no` | 对外绑定编号（`WB` + 时间戳 + 随机段，与 `demand_no` 同风格） |
| `openid` | VARCHAR(64) | NOT NULL, `uk_openid` | 微信 OpenID（**本小程序内唯一**；一微信一账号一角色的执行点） |
| `unionid` | VARCHAR(64) | NULL, `uk_unionid` | 预留跨应用标识（本期可空；有则建唯一约束） |
| `account_id` | BIGINT UNSIGNED | NOT NULL | 关联 `account.id`（**不建外键**，与既有表风格一致，由应用层保证） |
| `role` | VARCHAR(16) | NOT NULL | 冗余 `account.role`（GUARDIAN/TEACHER），用于绑定冲突快速判定 |
| `phone_ref` | VARCHAR(32) | NULL | 指向 `ds_pii.pii_person.person_ref`（复用既有 `phone_enc` 存手机号密文，**域库不存密文**，遵循 V1 约定「业务表仅保存 *_ref 引用」） |
| `phone_hash` | CHAR(64) | NULL, `idx_phone_hash` | 手机号加盐 SHA-256，**仅用于不可逆查找**（二次放号校验），不还原明文 |
| `status` | VARCHAR(16) | NOT NULL DEFAULT 'ACTIVE' | ACTIVE / UNBOUND |
| `bound_at` | DATETIME(3) | NOT NULL | 绑定时间（UTC） |
| `unbound_at` | DATETIME(3) | NULL | 解绑时间（保留历史记录，**禁止物理删除**，宪法留痕要求） |
| `created_at` / `updated_at` | DATETIME(3) | NOT NULL | 时间戳 |
| `version` | BIGINT UNSIGNED | NOT NULL DEFAULT 0 | 乐观锁 |

索引：`uk_openid(openid)`、`uk_unionid(unionid)`、`idx_account (account_id, status)`、`idx_phone_hash`。

**校验规则**
- 一个 `openid` 在 `status=ACTIVE` 下 MUST 只对应一个账号（`uk_openid` 全局唯一 + 解绑置 UNBOUND 保留历史）。
- 一个 `account_id` MUST 只有一条 ACTIVE 绑定；换绑 = 旧记录 UNBOUND + 新记录 ACTIVE（同事务）。
- 绑定/换绑 MUST 写 `audit_log`（`action=WECHAT_BIND` / `WECHAT_UNBIND`）。
- **二次放号防护**：绑定时若 `phone_hash` 指向的账号 ≠ `openid` 当前绑定账号 → 返回 409，要求人工核验，
  MUST NOT 静默迁移绑定（spec Edge Case）。

**关系**：`wechat_binding.account_id` → `account.id`（N:1，实际 1:1 由唯一约束保证）。

---

## 1.1 account_phone（新增，`ds_domain`，迁移 `V26__account_phone.sql`）

FR-121「手机号命中既有家长账号则绑定、否则自动开通」的**前置基座**：现状 `account` 表**不存任何手机号**
（仅 `account_no/username/role`），Web/dev 账号无手机号可查，单靠 `wechat_binding.phone_hash` 无法判定
「该手机号是否已有平台账号」——它只在已完成微信绑定的记录里存在。故新增账号-手机号映射表。

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | BIGINT UNSIGNED | PK, auto | 主键 |
| `account_id` | BIGINT UNSIGNED | NOT NULL, `idx_account` | 关联 `account.id` |
| `phone_hash` | CHAR(64) | NOT NULL, `uk_phone_hash` | 手机号加盐 SHA-256（与 `wechat_binding.phone_hash` 同盐口径），**仅用于不可逆查找** |
| `phone_ref` | VARCHAR(32) | NOT NULL | 指向 `ds_pii.pii_person.person_ref`（手机号密文，域库不存明文） |
| `source` | VARCHAR(16) | NOT NULL | WECHAT_BIND / MANUAL（写入来源，供审计） |
| `created_at` / `updated_at` | DATETIME(3) | NOT NULL | 时间戳 |

**规则**：手机号明文 MUST NOT 入 `ds_domain`；写入点为 `WechatAuthService.bind`（成功建号或绑定后 upsert）；
FR-121 判定顺序：`phone_hash` 命中 `account_phone` → 取 `account_id`/`role` → 家长则绑定、教师则引导入驻；
未命中则自动开通 GUARDIAN 账号并写入本表 + `wechat_binding`。二次放号校验（§1）改为**同时比对**
`account_phone` 与 `wechat_binding.phone_hash`，不一致同样 409 禁静默迁移。

**回滚**：纯增量表，不改动 `account`；未启用微信时本表为空，对既有 Web 与测试零影响。

---

## 2. trip_point（新增，`ds_domain`，迁移 `V24__trip_point.sql`）

节点式行程位置点（FR-117）。**替代**「持续后台轨迹」的采集模型，一次上报一行，只追加不修改。

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | BIGINT UNSIGNED | PK, auto | 主键 |
| `point_no` | VARCHAR(32) | NOT NULL, `uk_point_no` | 位置点编号（`TP` + 时间戳 + 随机段） |
| `lesson_no` | VARCHAR(32) | NOT NULL, `idx_lesson_time` | 关联课次（与 `safety_event.lesson_no` 同域） |
| `point_type` | VARCHAR(16) | NOT NULL | DEPART / ARRIVE / MANUAL（枚举白名单） |
| `latitude` | DECIMAL(10,7) | NOT NULL | 纬度（WGS-84，与 `safety_event.latitude` 同精度口径） |
| `longitude` | DECIMAL(10,7) | NOT NULL | 经度 |
| `accuracy_m` | INT UNSIGNED | NULL | 定位精度（米），客户端上报，可空 |
| `source` | VARCHAR(16) | NOT NULL DEFAULT 'DEVICE' | DEVICE / MANUAL_CONFIRM（无定位来源不走本表，见 §4） |
| `recorded_at` | DATETIME(3) | NOT NULL | 客户端采集时间（UTC） |
| `created_at` | DATETIME(3) | NOT NULL | 服务端落库时间（UTC） |

索引：`idx_lesson_time (lesson_no, recorded_at)`。

**校验规则**
- MUST 校验请求者是该课次的教师本人（归属），否则 403（继承 OwnershipInterceptor 语义）。
- `recorded_at` MUST 落在课次预约时段 ±2h 内，越界拒绝（防止批量回填历史轨迹）。
- 家长读权限：MUST 仅该课次所属学生的监护人可读（FR-117「仅关联课次的家长与运营可见」）。
- **与 `safety_event` 同构的三条规则**（V17 迁移既有做法，保持一致以免两套安全数据口径不一）：
  ① append-only —— 建 `BEFORE DELETE` 触发器禁止物理删除；② 坐标保留 90 天后仅清理
  `latitude/longitude`，`point_type/lesson_no/recorded_at` 等元数据保留；③ 保留期与访问控制复用
  既有安全域清理任务（FR-119）。撤回授权后 MUST 停止新增采集，历史点按上述保留期处理，
  MUST NOT 提供额外删除通道。

**关系**：`trip_point.lesson_no` → `lesson.lesson_no`（N:1）。

---

## 3. subscribe_grant（新增，`ds_domain`，迁移 `V25__subscribe_grant.sql`）

订阅消息一次性授权票据（FR-114/FR-116）。微信语义是「一次授权一次下发」，故票据必须显式建模并核销。

| 列 | 类型 | 约束 | 说明 |
|---|---|---|---|
| `id` | BIGINT UNSIGNED | PK, auto | 主键 |
| `grant_no` | VARCHAR(32) | NOT NULL, `uk_grant_no` | 票据编号（`SG` + 时间戳 + 随机段） |
| `receiver_account_id` | BIGINT UNSIGNED | NOT NULL | 订阅人账号 |
| `event_type` | VARCHAR(32) | NOT NULL | LESSON_REMINDER / CONFIRM_LESSON_NUDGE / VERIFY_RESULT / REFUND_PROGRESS（白名单，与运营文案一一对应） |
| `template_id` | VARCHAR(64) | NOT NULL | 微信订阅消息模板 ID（**来自配置中心，不硬编码**） |
| `status` | VARCHAR(16) | NOT NULL | PENDING / SENT / FAILED / EXPIRED |
| `biz_ref` | VARCHAR(64) | NULL | 业务引用（如 lessonNo/orderNo），用于去重与溯源 |
| `sent_at` | DATETIME(3) | NULL | 实际下发时间 |
| `fail_reason` | VARCHAR(256) | NULL | 下发失败原因（微信 errcode/errmsg），仅日志用途 |
| `created_at` / `updated_at` | DATETIME(3) | NOT NULL | 时间戳 |

索引：`uk_dedupe (receiver_account_id, event_type, biz_ref)` —— **数据库层兜底 FR-116 去重**
（biz_ref 为空时不参与去重，此时依赖 Redis SETNX）。

**校验规则**
- 一张 PENDING 票据 MUST 只能成功核销一次（`status` 条件更新，0 行即视为已被消费）。
- 下发失败 MUST 置 FAILED 并记 `fail_reason`，**MUST NOT 回滚或阻塞业务状态推进**（FR-115/AC3）。
- 票据有效期 7 天（可配），超时置 EXPIRED；过期票据不可核销。

**关系**：`subscribe_grant.receiver_account_id` → `account.id`（N:1）。

---

## 4. Redis 键空间（新增，无表）

| 键 | 类型 | TTL | 用途 | 替换的现有实现 |
|---|---|---|---|---|
| `trip:share:{lessonNo}` | STRING(1/0) | 课次结束后 2h | 行程共享开关 | **替换** `TripShareRegistry` 的 `ConcurrentHashMap`（重启即失、多实例不共享） |
| `notify:{eventType}:{accountNo}:{bizRef}` | STRING(setnx) | 24h | 订阅消息去重前置（快于查库） | 新增 |
| `wx:acct:token` | STRING | 100min | 微信 access_token 缓存（有效期 7200s，提前刷新） | 新增 |

`access_token` MUST 单点刷新（分布式锁 `wx:acct:token:lock`），避免多实例并发刷新互相顶掉。

---

## 5. 对既有实体的**只读**复用（不改结构）

| 实体 | 本特性如何使用 | 明确不做 |
|---|---|---|
| `account` | 微信绑定指向它；`role` 决定移动端进入家长还是教师界面 | 不加列、不加登录密码校验逻辑（沿用现状 + dev 端点生产关闭） |
| `safety_event` | 到课打卡继续写它（含 `CHECKIN`/`SOS`）；新增 `summary` 中体现手动来源 | 不加列；手动打卡通过 `summary` 前缀 + `latitude/longitude` 为空表达（见下） |
| `lesson` / `order` | 行程与消息按课次/订单关联；订单支付仅新增「取微信支付参数」步骤 | 不改订单状态机 `CREATED→PAID→IN_ESCROW` |
| `student_profile` / `demand_profile` | 建档与匹配走既有服务 | 不引入学生独立账号（Out of Scope） |

**手动打卡的表达方式（FR-112）**：`CheckinService` 现有实现要求坐标非空并做半径校验，无法表达
「无定位手动确认」。设计为**新增独立动作**而非改造既有打卡：
`POST /v1/teacher/lessons/{lessonNo}/checkin-manual` → 写 `safety_event(event_type=CHECKIN,
latitude=NULL, longitude=NULL, summary='手动确认到课（无定位来源）…')`。
如此既保留既有打卡的强校验语义（不被削弱），又让运营在纠纷场景可一眼辨识数据来源。

---

## 实体关系（简化）

```text
account 1 ── 1 wechat_binding (ACTIVE)        微信身份 ↔ 平台账号
account 1 ── N subscribe_grant                订阅票据（按事件类型 + 业务引用去重）
lesson  1 ── N trip_point                     节点式位置点（教师写、家长+运营读）
lesson  1 ── N safety_event                   既有：打卡 CHECKIN / 求助 SOS
lesson  1 ── 0..1 trip:share:{lessonNo}       Redis 开关（首访打卡前置）
order   1 ── N lesson                         既有，不变
```

## 迁移与回滚

- 3 张新表均为**纯增量**，不修改/删除既有列 → 对现有 Web 与测试零影响。
- `TripShareRegistry` 改为 Redis 实现属**行为变更**：MUST 保留原接口 `TripSharePort`，
  以配置 `dianshi.trip.store=redis|memory`（默认 redis）支持回退，单测覆盖两种实现。
- 回滚顺序：先关 `dianshi.wechat.pay.enabled` → 关微信登录入口（前端）→ 表与迁移保留（不 DROP，留痕）。
