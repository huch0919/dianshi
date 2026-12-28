# 点师平台概要设计

> 版本：v1.0（2026-12-08）
> 对应规格：[spec.md](../specs/001-baseline-platform-spec/spec.md) · [plan.md](../specs/001-baseline-platform-spec/plan.md) · [data-model.md](../specs/001-baseline-platform-spec/data-model.md)
> 适用代码：`backend/`（Java 17 + Spring Boot 3.3.5）、`frontend/`（Vue 3 + Vite）

---

## 1. 文档目的与范围

本文描述「点师」平台基线的概要设计：整体架构、模块边界、关键技术决策、数据分布、核心业务链路、接口与错误模型、前端与部署方式，以及非功能设计。

不覆盖：具体字段级接口契约（见 `contracts/*.yaml`）、逐条任务实施记录（见 `tasks.md`）、
完整数据字典（见 `data-model.md`）。

---

## 2. 系统概览

点师是面向 K12 学科类（语文/数学/英语等）与非学科类（艺术/体育/素养等）的一对一上门/线上家教撮合与履约平台，核心能力：

1. **家长侧**：孩子建档、需求匹配、试课、购买课时包、消课确认、评价、安全中心。
2. **教师侧**：入驻审核、档案与排期、完课、收入、信用积分、安全打卡与求助。
3. **运营侧**：资质审核、异常评价、纠纷工单、处置记录、质量指标、数据导出。
4. **资金侧**：第三方托管入账、按课次结算、退款、日对账，平台不持有课时费。
5. **安全侧**：行程共享、到课打卡、一键求助、安全事件留痕与保留期管理。

设计目标：模块可独立演进、资金与积分严格隔离、关键动作可审计、未成年人数据受保护、
高风险操作可追溯且不可篡改。

---

## 3. 总体架构

```mermaid
flowchart TB
    Browser[浏览器 SPA] -->|同源 /v1/**| API[platform-api 控制器层]
    API --> ID[identity]
    API --> CAT[catalog]
    API --> DEM[demand]
    API --> MAT[matching]
    API --> BOK[booking]
    API --> SET[settlement]
    API --> REP[reputation]
    API --> SAF[safety]
    API --> OPS[ops]

    BOK -->|端口| SET
    MAT --> CAT
    BOK --> DEM
    BOK --> CAT
    OPS -->|只读导出端口| CAT
    OPS -->|只读导出端口| REP
    OPS -->|只读导出端口| BOK

    ID --> DB_DOM[(ds_domain)]
    CAT --> DB_DOM
    DEM --> DB_DOM
    MAT --> DB_DOM
    BOK --> DB_DOM
    REP --> DB_DOM
    SAF --> DB_DOM
    OPS --> DB_DOM

    SET --> DB_SET[(ds_settlement)]
    ID --> DB_PII[(ds_pii)]

    BOK -. Outbox .-> MQ[(RocketMQ)]
    SET -. Outbox .-> MQ
    REP -. Outbox .-> MQ
    SAF -. Outbox .-> MQ
    MQ -. lesson-confirmed .-> SET
    MQ -. settlement .-> BOK
    MQ -. notify .-> NOTIFY[通知消费方]
```

### 3.1 分层

| 层 | 位置 | 职责 |
|---|---|---|
| 启动与装配 | `platform-bootstrap` | Spring Boot 入口、三数据源、Flyway、跨域适配器、MVC/静态资源 |
| 接口层 | `platform-api` + 各模块 `web`/`export` 包 | REST 控制器、鉴权拦截、契约错误映射 |
| 应用层 | 各模块 `app`/`*Service` | 用例编排、事务边界、幂等、状态机推进 |
| 领域层 | 各模块 `domain` | 实体、仓储接口、状态定义、不变量 |
| 基础设施层 | 各模块 `*Repository`（JDBC） | SQL 读写、乐观锁、JSON/POINT 映射 |
| 公共能力 | `platform-common` | 错误模型、审计、幂等、Outbox、MQ、脱敏、导出切片 |

### 3.2 模块职责

| 模块 | 职责 | 关键依赖 |
|---|---|---|
| `platform-common` | 统一错误码/响应、审计上下文、幂等引擎、Outbox/MQ、脱敏、导出模型 | 无业务依赖 |
| `identity` | 账号、登录签发 JWT、家长同意、PII 加密与导出 | 公共层、`ds_pii` |
| `catalog` | 教师档案、入驻审核、资质到期扫描、ES 索引同步、资质导出 | 公共层 |
| `demand` | 学生档案、需求档案、监护人同意、档案导出 | 公共层 |
| `matching` | 六维特征打分、候选快照、追问解释、放宽建议 | `catalog`、`demand` |
| `booking` | 试课、订单、排课、完课、消课确认、退费、换师 | `demand`、`catalog`、`settlement` 端口 |
| `settlement` | 托管账户、回调验签、台账、结算消费、退款、对账 | 公共层、`ds_settlement` |
| `reputation` | 评价、防刷权重、信用积分台账与快照、权益兑换、评价/积分导出 | 公共层、`catalog` 只读 |
| `safety` | 行程共享、到课打卡、一键求助、事件留痕与保留期 | 公共层 |
| `ops` | 运营审核、异常评价、纠纷工单、账号处置、质量指标、导出编排 | 只经端口读取各域 |
| `platform-api` | 统一 MVC 配置、鉴权/归属拦截器、契约测试 | 各域 |
| `platform-bootstrap` | 装配、SPI 适配器、配置、打包运行 | 全部模块 |

### 3.3 依赖规则

- 业务模块之间通过**接口端口**协作，禁止跨域直读对方表。
- `matching` 不依赖 `settlement`；`ops` 不注入业务数据源，只经导出端口读取。
- `settlement` 不写业务库（`lesson`/`order` 由 booking 依据事件推进）；`booking` 不写资金表。
- `reputation` 不产生任何资金流水（积分只产权益）。

---

## 4. 关键设计决策

| 编号 | 决策 | 理由 |
|---|---|---|
| D1 | **三数据源隔离**：`ds_domain`（主）、`ds_settlement`（资金）、`ds_pii`（敏感信息） | 资金与 PII 独立库、独立账号，降低越权与泄露半径 |
| D2 | **JDBC + SQL 显式映射**（不用 JPA/MyBatis） | 资金/状态类 SQL 可控、易审计，避免隐式更新 |
| D3 | **交易日态机**：`TransitionGuard` + 模块内状态白名单 | 非法迁移在应用层与数据库约束双重拦截 |
| D4 | **Outbox + RocketMQ** | 本地事务与消息同库落库，异步驱动结算/状态回写，支持重放 |
| D5 | **幂等引擎**（Redis + 请求指纹） | 下单、确认、评价、兑换、回调等重复请求只产生一次业务结果 |
| D6 | **端口-适配器**跨域协作 | 模块边界可测试，`ops` 导出只读、`settlement` 不跨库 |
| D7 | **资金事实以台账为准** | `escrow_account.total_in` 与 `settlement_ledger` 对账，差异阻断结算 |
| D8 | **积分不可变现** | 兑换白名单三值，权益参数落库，无任何金额字段 |
| D9 | **未成年人保护前置** | 建档强制监护人同意；导出按主体屏蔽敏感字段并标记 `minorMasked` |
| D10 | **审计与不可删除** | 关键动作写 `audit_log`；`credit_event`、`safety_event` 由触发器拒绝 UPDATE/DELETE |
| D11 | **前端同源托管** | 生产构建由后端 8080 直接托管 `frontend/dist`，减少部署组件 |

---

## 5. 数据设计概览

### 5.1 数据源

| 数据源 | 账号（开发默认） | 内容 |
|---|---|---|
| `ds_domain` | `app_domain/app_domain_dev` | 账号、教师、需求、匹配、订单、课次、评价、积分、安全、运营、导出任务 |
| `ds_settlement` | `app_settlement/app_settlement_dev` | 托管账户、回调原文、资金台账、退款单、对账批次 |
| `ds_pii` | `app_pii/app_pii_dev` | 人员敏感信息（加密存储） |

迁移由 Flyway 管理：`ds_domain` V1–V22、`ds_settlement` V0–V2、`ds_pii` V0–V1。

### 5.2 核心表

| 库 | 表 | 说明 |
|---|---|---|
| domain | `account` / `account_action` | 账号与运营处置（降权/冻结/清退） |
| domain | `teacher` / `application_record` / `credential` | 教师档案、入驻申请、资质 |
| domain | `student_demand` / `student_profile` | 学生档案与需求 |
| domain | `match_result` | 匹配候选快照（可复现、可追问） |
| domain | `trial_lesson` / `order` / `lesson` | 试课、课时包订单、课次 |
| domain | `teacher_switch` | 换师记录（退款额、待仲裁额、次数） |
| domain | `review` | 评价（一单一评唯一键） |
| domain | `credit_event` / `credit_snapshot` / `credit_redemption` | 积分事件、月快照、权益兑换 |
| domain | `safety_event` / `policy_binding` / `shared_room*` | 安全事件、保险、共享教室 |
| domain | `ops_case` / `dispute` / `export_task` | 工单、纠纷、导出任务 |
| domain | `audit_log` / `outbox_message` / `idempotency*` | 审计、本地消息、幂等 |
| settlement | `escrow_account` | 订单托管账户（入账/结算/退款/余额） |
| settlement | `settlement_ledger` | 资金台账（ESCROW_IN / LESSON_SETTLE / PLATFORM_FEE / REFUND_OUT / ADJUST） |
| settlement | `escrow_callback` / `refund_record` / `reconcile_batch` | 回调原文、退款单、对账批次 |

关键约束：

- `settlement_ledger.uk_lesson_entry (lesson_no, entry_type)`：一课次仅一条结算流水。
- `review.uk_order_reviewer (lesson_no, reviewer_role, reviewer_account_id)`：一单一评。
- `escrow_account` CHECK：`balance = total_in - total_settled - total_refunded ≥ 0`。
- 触发器：`credit_event`、`safety_event` append-only。

---

## 6. 核心业务链路

### 6.1 建档 → 匹配 → 追问

1. 家长创建学生/需求档案；学段为 `PRIMARY/JUNIOR` 必须携带 `guardianConsent`，否则 `422 MINOR_CONSENT_REQUIRED`。
2. `matching` 按六维特征（SUBJECT/TIME/LOCATION/STYLE/SIMILAR_EFFECT/CREDIT）加权打分，落 `match_result` 快照。
3. 同一需求同版本重复匹配返回同一 `matchNo`，候选顺序稳定；追问直接复用快照，`Σ contribution = totalScore`。
4. 候选不足返回 `409 INSUFFICIENT_TEACHERS`，附带可放宽项与预估新增候选数。

### 6.2 教师入驻审核

1. 教师提交入驻申请（幂等），状态 `PENDING`。
2. 运营审核通过后同步 ES 索引；驳回需给原因。
3. 资质到期扫描任务将过期教师推进 `EXPIRED` 并移出索引，匹配不可见。

### 6.3 下单 → 托管 → 消课 → 结算

```mermaid
sequenceDiagram
    participant G as 家长
    participant B as booking
    participant S as settlement
    participant MQ as RocketMQ
    G->>B: POST /v1/orders
    B->>S: 建托管账户（expected_total_cents）
    G->>S: 托管回调 DEPOSIT+SUCCESS（X-Escrow-Signature）
    S->>B: 事件 ORDER_IN_ESCROW（MQ）
    B->>B: 排课（lesson SCHEDULED）
    B->>MQ: LESSON_CONFIRMED
    MQ->>S: 消费结算（幂等键 orderNo:settle:lessonNo）
    S->>S: LESSON_SETTLE + PLATFORM_FEE
    S->>B: SETTLE_COMPLETED
    B->>B: lesson → SETTLED
```

- 结算金额：`fee = round(unit_price × fee_bps / 10000)`，`net = unit_price − fee`。
- 重复确认/重复消费不产生第二条 `LESSON_SETTLE`。
- `escrow_account` 入账金额必须等于 `expected_total_cents`，否则回调 `process_status=FAILED` 且不入账。

### 6.4 未确认超时仲裁

`ConfirmTimeoutJob` 每 60s 扫描 `PENDING_CONFIRM` 且 `confirm_deadline` 已过的课次，
推进 `PENDING_ARBITRATION`；该状态为终态，既不结算也不退款，金额单独列示等待运营仲裁。

### 6.5 评价与积分

- 消课后家长/学生可各评一次；同课次同角色重复提交 `409`。
- 防刷：关联方/同设备/无履约记录可降权（`weight_bps`）。
- 积分台账 append-only，任意时点分值 = 最近快照 + 后续事件 delta。
- 兑换仅限 `EXPOSURE_QUOTA / PRIORITY_BOOST / FEE_TIER`；`CASH` 等 `422` 且不扣分；同类权益生效期内重复兑换 `409`。

### 6.6 换师与退费

- 可退金额 = `(package_lessons − 已消 − 待仲裁) × unit_price`；待仲裁金额单独扣减不退。
- 换师复用退款受理（幂等键 `orderNo:refund`），记录 `teacher_switch` 并累计同包换师次数。
- 教师端仅见原因码与脱敏描述，不见家长/学生身份。

### 6.7 数据导出

- 教师：`POST /v1/teacher/export` → `export_task`（DONE）+ 24h 下载凭证；文件含资质/评价/成交/积分四类。
- 家长：按主体导出，未成年人命中屏蔽字段并置 `minorMasked=true`。
- 文件 SHA-256 写入 `file_digest`，下载时校验凭证、有效期与摘要。
- `ops` 通过只读导出端口聚合，禁止跨域直查业务库。

### 6.8 安全

- 首访强制开启行程共享，否则打卡 `409`；超出授课半径拒绝打卡。
- 一键求助落 `safety_event` 并经 Outbox 同时通知家长与运营；5 分钟内重复触发合并同一单号。
- 安全事件 90 天后清理坐标，摘要保留；记录不可删除。

---

## 7. 接口与错误模型

### 7.1 接口约定

- 前缀：对外 `/v1/**`；内部服务间 `/internal/**`（`X-Internal-Token`）；健康检查 `/actuator/health`。
- 鉴权：`Authorization: Bearer <JWT>`，`AuthInterceptor` 拦截 `/v1/**`；归属由 `OwnershipInterceptor` 二次校验。
- 写接口支持 `Idempotency-Key`；响应统一 `{code, message, traceId, data}`。
- 状态码：创建 `201`、受理 `202`、查询 `200`。

### 7.2 错误码（节选）

| 错误码 | HTTP | 含义 |
|---|---|---|
| `40000` | 400 | 请求参数不合法 |
| `40100` | 401 | 未认证或登录过期 |
| `40300` | 403 | 无权访问 |
| `40400` | 404 | 资源不存在（含静态资源缺失） |
| `40900` | 409 | 状态冲突 |
| `40901`–`40906` | 409 | 幂等冲突、非法迁移、积分不足/同类已兑换 |
| `42200` | 422 | 缺少监护人同意 |
| `42201` | 409 | 可用教师不足 |
| `42203` | 422 | 积分权益类型不在白名单 |
| `50000` | 500 | 服务内部错误 |

> `42202` 曾用于「学科类培训不支持受理」，随平台定位扩展至学科类而废弃；该号段保留不重分配，
> 历史日志中出现即表示来自旧版本。

---

## 8. 前端设计

- 技术栈：Vue 3 + TypeScript + vue-router（HTML5 History）。
- 角色路由：`/parent/**`、`/teacher/**`、`/ops`。
- API 客户端：开发环境 `VITE_API_BASE` 默认 `/api` 经 Vite 代理；生产构建默认空前缀，直连 `/v1`。
- 页面模块：`modules/parent`、`modules/teacher`、`modules/ops`。
- Mock：`npm run smoke:mock` 以内存后端跑断言，覆盖家长/教师/运营关键流程。

### 8.1 8080 同源托管

- `StaticSpaConfig` 将 `frontend/dist` 挂到 `/**`；无扩展名的非接口路径回退 `index.html`。
- `/v1`、`/internal`、`/actuator` 前缀不做回退，保持接口 404/401 语义。
- 根路径 `/` 显式转发 `index.html`；静态资源缺失统一 404，不打未预期异常日志。
- 目录由 `dianshi.web.static-dir` 配置（默认 `frontend/dist`，可用 `WEB_STATIC_DIR` 覆盖）；
  目录不存在时跳过托管，不影响纯 API 启动。
- 关闭 Spring Boot 默认静态映射（`spring.web.resources.add-mappings=false`）避免路由竞争。

### 8.2 微信小程序（002 移动端）

- 技术栈：Taro 4 + React 18 + TypeScript，构建目标 weapp，源码 `miniprogram/`（与 `frontend/` 平级）。
- 分包：主包仅通用页（登录/角色分流/账号/消息），`pages/parent`、`pages/teacher` 按角色懒加载。
- 请求层：`src/core/http.ts` 对齐 Web 的 `{code,message,traceId,data}` 信封，写操作自动注入
  `Idempotency-Key`，401 走一次静默重登后重放（幂等键复用，不重复提交）。
- 会话：JWT 与角色本地持久化，冷启动直接恢复；无会话回登录引导页，不白屏（FR-103）。
- 兼容策略见 [mobile-compat.md](./mobile-compat.md)。

认证与绑定链路（FR-101/FR-102/FR-121）：

1. `wx.login()` → `POST /v1/auth/wechat/login`：命中 `wechat_binding` ACTIVE 直接签发既有 JWT；
2. 未命中 → 手机号授权码 → `POST /v1/auth/wechat/bind`：
   手机号命中家长账号则绑定、命中教师账号 409 引导入驻、无账号则自动开通 GUARDIAN；
3. 手机号明文仅入 `ds_pii`，域库只存 `phone_ref` 与加盐 `phone_hash`；`account_phone` 承担
   「手机号 → 账号」反查（`account.username` 保持非手机号编号）；
4. 绑定/解绑/换绑写 `audit_log`（`WECHAT_BIND`/`WECHAT_UNBIND`），解绑保留历史（`UNBOUND`）。

002 新增端点清单：

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/v1/auth/wechat/login` | 微信 code 换登录态（匿名可达） |
| POST | `/v1/auth/wechat/bind` | 手机号授权后绑定（幂等键必填，409 平铺 `reason`） |
| GET/DELETE | `/v1/account/wechat-binding` | 绑定查询/解绑（需登录，不限定角色） |
| POST/GET | `/v1/notify/subscriptions` | 订阅票据登记/本人记录（模板 ID 由服务端解析） |
| POST | `/v1/teacher/safety/trip-share` | 行程共享开关（对齐 Web 既有约定） |
| POST | `/v1/teacher/lessons/{lessonNo}/trip-points` | 节点式位置点上报（±2h 窗口） |
| GET | `/v1/parent/lessons/{lessonNo}/trip` | 家长查看行程（仅本课次监护人） |
| POST | `/v1/teacher/lessons/{lessonNo}/checkin-manual` | 无定位手动确认到课（显式无坐标） |
| POST | `/v1/parent/safety/sos` | 家长一键求助（坐标可空，教师路径沿用 `/v1/teacher/safety/sos`） |
| POST | `/v1/orders/{orderNo}/wechat-pay-params` | 微信支付参数（R1 闸门：默认 503，代收 bean 不加载） |

行程与安全（US4）：

- 位置点只追加（库层 `BEFORE DELETE` 触发器），一次上报一行，**不采集持续后台轨迹**；
- `RetentionJob` 同一 90 天口径清理 `safety_event` 与 `trip_point` 的坐标，元数据保留；
- 定位被拒绝时降级：打卡走手动确认、行程降级为纯状态流转、求助允许无坐标（FR-112/FR-119）。

订阅消息（US3）：

- 一次授权一次下发：票据 `PENDING → SENT/FAILED`，7 天过期置 `EXPIRED`；
- Redis `notify:{eventType}:{accountNo}:{bizRef}` SETNX 前置去重，库层 `uk_dedupe` 兜底；
- 下发失败只记 `FAILED` 与日志，不回滚业务；未订阅/未绑定微信静默跳过（消息是增强通道）。
- 事件链路（T058）：`VERIFY_RESULT`（catalog 审核结果）、`LESSON_REMINDER`/`CONFIRM_LESSON_NUDGE`
  （booking `LessonNotifyJob` 扫描）经 Outbox 发布；`REFUND_COMPLETED`/`REFUND_FAILED` 复用 settlement
  既有事件并翻译为 `REFUND_PROGRESS`。bootstrap 以独立 consumer group `dianshi-notify-consumer`
  订阅 `notify`/`settlement`/`lesson-confirmed`，由 `NotifyEventConsumer` 解析接收人后调用
  `SubscribeMessageService.deliver`；接收人解析经 `NotifyAudiencePort` 适配，ops 不依赖业务模块。

微信支付入托管（US1-AC8，R1 合入闸门，默认关闭）：

- 现状：`dianshi.wechat.pay-enabled=false` 时 `WechatPayConfig` 不加载，`POST /v1/orders/{orderNo}/wechat-pay-params`
  返回 `503`；置 `true` 时注册的是桩 `WechatEscrowPayClient`（直接 503），真实代收客户端待托管方文档与沙箱。
- 代码边界：booking 经 `SettlementPort.requestWechatPayParams` 调 settlement；settlement 由
  `WechatEscrowCollectService` 按 ACTIVE 微信绑定取 openid 后调用 `WechatEscrowPayClient` 端口；
  支付结果只由托管方回调既有 `POST /internal/escrow/deposit-callback` 推进（`markEscrowDeposited` 状态机零改动），
  **不引入平台商户号收款路径**（宪法 II）。
- R1 联调前需外部提供：托管方《支付通道与接口说明》（代收下单/回调/对账，涉及退款另附）、沙箱地址与商户凭据、
  回调验签密钥、微信侧支付能力与域名配置；接口字段、签名算法、错误码一律以正式文档为准，不预先编造。
- 落地流程：归档托管方文档 → 在 `WechatPayConfig` 把桩替换为真实 HTTP 客户端（仅依赖
  `WechatEscrowPayClient.PayCommand/PayOrder`）→ 新增配置键全部环境变量注入（键名以文档为准、不入仓）→
  补适配器单测（幂等键透传、超时/错误码映射）→ 仅测试/预发环境开 `DIANSHI_WECHAT_PAY_ENABLED=true` 按
  quickstart M4 真机验证（`escrowTxnNo` 与订单 1:1、日对账 `diff_amount=0`）→ 通过后更新
  `specs/001-baseline-platform-spec/risks.md` 的 R1 与 clarify Q2 结论；未通过保持关闭并按置灰+提示路径回退。
- 已有可复用配置键：`dianshi.wechat.pay-enabled`（开关，默认 false）、`dianshi.escrow.callback-secret`（回调验签）。

---

## 9. 定时任务

| 任务 | 频率 | 职责 |
|---|---|---|
| `VerifyExpiryJob` | 60s | 资质到期扫描，教师转 `EXPIRED` 并移出索引 |
| `ConfirmTimeoutJob` | 60s | 确认超时转 `PENDING_ARBITRATION` |
| `AccountActionService.enforce` | 30s | 处置落地兜底（冻结/清退/降权） |
| `OutboxRelayScheduler` | 5s | Outbox 消息投递与重试 |
| `RefundRetryScheduler` | 60s | 退款失败重试与转人工 |
| `DisputeTimeoutJob` | 每日 02:45 UTC | 纠纷超时处理 |
| `DailyReconcileJob` | 每日 02:00 UTC | 日对账，差异写入批次并阻断当日结算 |
| `CreditReplayJob` | 每月 1 日 00:05 UTC | 积分快照生成 |
| `RetentionJob` | 每日 03:30 UTC | 安全事件与行程位置点 90 天坐标清理（元数据保留） |
| `LessonNotifyJob` | 60s（可配） | 开课提醒与确认消课催办扫描，仅发布 Outbox 事件（T058） |

---

## 10. 部署与运行

### 10.1 中间件

`backend/deploy/docker-compose.yml`：MySQL、Redis、Elasticsearch、RocketMQ namesrv/broker 五个容器，
MySQL 初始化三库（`ds_domain`、`ds_settlement`、`ds_pii`）。

### 10.2 后端

```bash
cd backend
mvn -q clean package -DskipTests
java -jar platform-bootstrap/target/platform-bootstrap-0.1.0-SNAPSHOT.jar
```

关键环境变量：

| 变量 | 默认 | 说明 |
|---|---|---|
| `MQ_ENABLED` | `false` | 开启 RocketMQ 生产/消费（E2E 与生产需 `true`） |
| `DS_HOST` | `localhost` | 数据库主机 |
| `DS_*_PASSWORD` | 开发默认 | 三库密码 |
| `REDIS_HOST/PORT` | `localhost:6379` | Redis |
| `WEB_STATIC_DIR` | `frontend/dist` | 前端静态目录 |
| `dianshi.export.dir` | `exports` | 导出文件目录（已加入 `.gitignore`） |

002 移动端新增配置键（`application.yml` 的 `dianshi.*`，密钥仅环境变量注入）：

| 键 | 环境变量 | 默认 | 说明 |
|---|---|---|---|
| `dianshi.wechat.app-id` / `app-secret` | `DIANSHI_WECHAT_APP_ID/APP_SECRET` | 空（未配置则微信端点报「渠道未启用」） | 小程序凭据，AppSecret 禁止入仓/入业务库 |
| `dianshi.wechat.pay-enabled` | `DIANSHI_WECHAT_PAY_ENABLED` | `false` | R1 合入闸门：微信支付入托管验证通过前保持 false |
| `dianshi.wechat.phone-salt` | `DIANSHI_WECHAT_PHONE_SALT` | dev 值 | `phone_hash` 加盐盐值，生产覆盖且不得轮换 |
| `dianshi.trip.store` | `DIANSHI_TRIP_STORE` | `redis` | 行程共享开关存储：`redis`（键 `trip:share:{lessonNo}`）/ `memory` 回退 |
| `dianshi.notify.enabled` | `DIANSHI_NOTIFY_ENABLED` | `false` | 订阅消息下发总开关 |
| `dianshi.notify.templates.*` | `DIANSHI_TPL_*` | 空 | 四类事件模板 ID（来自配置中心，不硬编码） |
| `dianshi.auth.dev-token-enabled` | `DIANSHI_AUTH_DEV_TOKEN_ENABLED` | `true` | dev 简化登录端点开关，生产置 `false`（T015） |
| `dianshi.auth.public-prefixes` | `DIANSHI_AUTH_PUBLIC_PREFIXES` | `/v1/auth/` | 匿名放行前缀；生产收紧为 `/v1/auth/wechat/` |

> R1 通过后落地真实代收客户端所需的新增配置键（沙箱地址、商户号、证书/密钥等）**暂不预置**在 `application.yml`：
> 键名以托管方正式文档为准，落地时一律经环境变量注入、不入仓、不落默认值（流程见 §8.2「微信支付入托管」）。

### 10.3 前端

```bash
cd frontend
npm ci
npm run dev     # 开发 5173，/api 代理到 8080
npm run build   # 产物 dist/，由 8080 同源托管
```

### 10.4 验证入口

```bash
# 后端单元 + 集成（Testcontainers、模块边界）
cd backend && mvn -q verify

# 契约测试
mvn -q -pl platform-api test -Dtest='*ContractTest'

# 端到端回归
powershell -File backend/deploy/tools/e2e-v1-matching.ps1
powershell -File backend/deploy/tools/e2e-v2-teacher-onboarding.ps1
powershell -File backend/deploy/tools/e2e-v3-booking.ps1
powershell -File backend/deploy/tools/e2e-v4-v9.ps1

# 峰值压测（50 QPS）
node backend/deploy/tools/load-test.mjs --qps 50 --seconds 10
```

---

## 11. 非功能设计

### 11.1 安全

- 三库分权；PII 加密存储，导出仅元数据与解密状态。
- 内部接口必须携带 `X-Internal-Token`；托管回调 HMAC 验签 + 时间戳 + nonce。
- 高风险动作（审核、处置、导出、求助）审计留痕；账号处置支持双人复核。
- 静态资源 404 与异常统一走全局错误模型，避免泄露堆栈。

### 11.2 性能与一致性

- 目标：匹配 p95 ≤ 800ms、消课确认 p95 ≤ 300ms（50 QPS 实测远低于目标）。
- 幂等键 + 唯一索引兜底并发重复；乐观锁 `version` 控制档案/订单更新。
- 结算与状态回写通过 MQ 解耦，消费端幂等；Outbox 保证不丢消息。
- 日对账以「ESCROW_IN 台账累计 = 托管账户 total_in 累计」为资金不变量，差异阻断结算。

### 11.3 可观测性

- 统一 `traceId` 贯穿响应与日志。
- 关键链路审计表可追溯；质量指标看板提供退款率、爽约率、纠纷率、一次消课成功率。

### 11.4 数据保留

- 安全事件坐标 90 天后清理，事件摘要保留。
- 积分事件与安全事件 append-only，不可物理删除。

---

## 12. 设计约束与已知取舍

| 项 | 现状 | 取舍说明 |
|---|---|---|
| 托管账户结算累计 | `escrow_account.total_settled` 未随结算推进 | 对账以 `total_in` 与台账为不变量；该列仅作明细展示 |
| 日对账触发 | 固定 UTC 02:00 | 回归用等价不变量校验，不能即时触发 |
| 静态托管 | 目录挂载 + SPA 回退 | 适合单体验证；生产可由 Nginx/CDN 前置 |
| Mock | 前端内存 Mock | 用于 UI 冒烟，不替代后端集成测试 |
| 搜索 | Elasticsearch 索引 | 审核/到期状态变更需保证索引最终一致 |

---

## 13. 参考文档

- 需求：[spec.md](../specs/001-baseline-platform-spec/spec.md)
- 技术计划：[plan.md](../specs/001-baseline-platform-spec/plan.md)
- 数据模型：[data-model.md](../specs/001-baseline-platform-spec/data-model.md)
- 接口契约：[contracts/](../specs/001-baseline-platform-spec/contracts/)
- 验收步骤：[quickstart.md](../specs/001-baseline-platform-spec/quickstart.md)
- 风险与缺口：[risks.md](../specs/001-baseline-platform-spec/risks.md) · [gaps.md](../specs/001-baseline-platform-spec/gaps.md)
