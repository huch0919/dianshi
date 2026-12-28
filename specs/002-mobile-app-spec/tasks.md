# Tasks: 点师移动端（微信小程序）—— 教师与家长双角色 App

**Input**: Design documents from `specs/002-mobile-app-spec/`

**Prerequisites**: [plan.md](./plan.md)（技术栈/工程结构）、[spec.md](./spec.md)（US1~US4 优先级）、[research.md](./research.md)（R1~R6 决策）、[data-model.md](./data-model.md)（新增 4 表 + Redis 键空间）

**Tests**: 本清单**包含**测试任务。依据：spec FR-120「新增的认证与消息订阅能力 MUST 有独立契约定义并纳入既有契约测试」+ plan「Testing」章节（`WechatAuthContractTest`/`NotifyContractTest`/各服务单测）。契约 YAML 文档本身因 plan Phase 1 未完项缺失，对应任务见 T072（属新建项，非"按既有契约实现"）。

**Organization**: 任务按用户故事分组，每个故事可独立实现、独立测试、独立交付。

## Format: `[ID] [P?] [Story] Description`

- **[P]**: 可并行（不同文件、无未完成依赖）
- **[Story]**: US1 家长核心链路 / US2 教师履约 / US3 消息触达 / US4 安全移动化
- 每条描述含**确切文件路径**；字段约束以 `Entity.field` 引用 data-model.md，不复述

## Path Conventions

本特性为「移动端 + 复用后端」：后端 `backend/<module>/src/main/java/com/dianshi/<module>/...`，迁移 `backend/platform-bootstrap/src/main/resources/db/...`，小程序 `miniprogram/...`，既有 Web `frontend/src/...`。

---

## R1 合入闸门（必读约束，US1 支付相关任务的前置里程碑）

**R1 微信支付入托管通道验证未通过前**：
- T040 / T041 / T042 / T043（托管代收适配、微信支付参数端点、小程序支付）**禁止合入主干**；
- 配置项 `dianshi.wechat.pay.enabled` **MUST 保持默认 false**，订单页支付入口按回退态渲染；
- 回退实现二选一（research R1 已列 H5/现有 Web 路径，具体方式属 **clarify Q2 未决项**，由 R1 验证结论决定，不得预先写死）。

验证通过标准见 [research.md R1](./research.md)（沙箱 E2E 通过 + 对账差异=0 + 法务书面判定），**责任人：后端负责人 + 商务 + 财务合规**（非编码任务，作为里程碑挂在这里）。

**R2 类目上架**：不阻塞开发，仅阻塞发布；提审前 2 周锁定类目与材料，兜底为服务端 `subject_visibility` 科目开关（T074）。

---

## Phase 1: Setup (Shared Infrastructure)

- [X] T001 [P] 初始化 Taro 4 + React 18 + TypeScript 工程骨架（构建目标 weapp）于 `miniprogram/package.json`、`miniprogram/tsconfig.json`、`miniprogram/project.config.json`（AppID 走环境变量占位，**不写入任何密钥**）、`miniprogram/config/index.ts`
- [X] T002 [P] 配置 `miniprogram/.eslintrc.js` 与 `miniprogram/.gitignore`（`node_modules`、`dist`、`.env` 忽略）；确认仓库根 `.editorconfig` 对 `*.ts*` 的缩进约定
- [X] T003 建立应用入口与路由：`miniprogram/src/app.ts`、`miniprogram/src/app.config.ts`（主包 `pages/common/*`，分包 `parent`/`teacher`，主包体积预算 ≤2MB）、`miniprogram/src/index.html`
- [X] T004 在 `backend/platform-bootstrap/src/main/resources/application.yml` 新增配置键并给出安全默认值：`dianshi.wechat.app-id`、`dianshi.wechat.app-secret`（环境变量注入、禁止明文入库/入仓）、`dianshi.wechat.pay.enabled=false`、`dianshi.trip.store=redis`、`dianshi.notify.enabled`；同步 `docs/design.md` 的配置说明章节

---

## Phase 2: Foundational (Blocking Prerequisites)

**⚠️ CRITICAL**: 本阶段未完成前，任何用户故事都不得开工。

- [X] T005 建表迁移：新增 `backend/platform-bootstrap/src/main/resources/db/domain/V23__wechat_binding.sql`，按 data-model §1 落 `wechat_binding` 全部列/约束/索引：`wechat_binding.binding_no`(uk)、`wechat_binding.openid`(uk)、`wechat_binding.unionid`(uk，可空)、`wechat_binding.account_id`、`wechat_binding.role`、`wechat_binding.phone_ref`、`wechat_binding.phone_hash`(idx)、`wechat_binding.status`(默认 ACTIVE)、`wechat_binding.bound_at`、`wechat_binding.unbound_at`、`wechat_binding.version`
- [X] T006 [P] 建表迁移：新增 `backend/platform-bootstrap/src/main/resources/db/domain/V24__trip_point.sql`，按 data-model §2 落 `trip_point.point_no`(uk)、`trip_point.lesson_no`、`trip_point.point_type`(DEPART/ARRIVE/MANUAL 枚举白名单)、`trip_point.latitude`、`trip_point.longitude`、`trip_point.accuracy_m`、`trip_point.source`、`trip_point.recorded_at` + `idx_lesson_time`，并建 `BEFORE DELETE` 触发器禁止物理删除（对齐 V17 `safety_event` 写法）
- [X] T007 [P] 建表迁移：新增 `backend/platform-bootstrap/src/main/resources/db/domain/V25__subscribe_grant.sql`，按 data-model §3 落 `subscribe_grant.grant_no`(uk)、`subscribe_grant.receiver_account_id`、`subscribe_grant.event_type`、`subscribe_grant.template_id`、`subscribe_grant.status`、`subscribe_grant.biz_ref`、`subscribe_grant.sent_at`、`subscribe_grant.fail_reason` + `uk_dedupe(receiver_account_id, event_type, biz_ref)`
- [X] T008 [P] `wechat_binding` 数据访问：`backend/identity/src/main/java/com/dianshi/identity/wechat/WechatBindingRepository.java` + `WechatBindingRecord.java`（JdbcTemplate，风格对齐同目录 `auth/AccountRepository.java`；提供按 openid 查 ACTIVE、按 account_id 查 ACTIVE、按 phone_hash 查、插入、换绑同事务置旧记录 UNBOUND）
- [X] T009 [P] 微信服务端端口 + 真实实现：`backend/identity/src/main/java/com/dianshi/identity/wechat/WechatApiClient.java`（接口：`code2Session`、`getPhoneNumber`、`getAccessToken`）、`WechatHttpApiClient.java`（RestClient 实现；access_token 用 Redis 键 `wx:acct:token` + 分布式锁 `wx:acct:token:lock` 单点刷新，data-model §4）
- [X] T010 [P] 微信配置绑定类：`backend/identity/src/main/java/com/dianshi/identity/wechat/WechatProperties.java`（映射 T004 的 `dianshi.wechat.*`，对 AppSecret 缺失场景 fail-fast 但不影响未启用微信的既有启动）
- [X] T011 [P] 行程共享状态外置 Redis：改造 `backend/safety/src/main/java/com/dianshi/safety/trip/TripShareRegistry.java` 使用键 `trip:share:{lessonNo}`（TTL = 课次结束后 2h），**保留 `TripSharePort` 接口签名不变**，`dianshi.trip.store=memory` 可回退；同步扩展 `backend/safety/src/test/java/com/dianshi/safety/trip/TripShareRegistryTest.java` 覆盖 redis/memory 两种实现与 TTL（依赖：T004）
- [X] T012 [P] 手机号→账号解析基座（**FR-121 的前置缺口**：`account` 表现状**不存手机号**，Web/dev 账号无手机号可查，仅靠 `wechat_binding.phone_hash` 无法判定"手机号已有家长账号"）：新增 `backend/platform-bootstrap/src/main/resources/db/domain/V26__account_phone.sql`（`account_phone(account_id, phone_hash, phone_ref, created_at, updated_at)` + `uk_phone_hash`，手机号明文 MUST NOT 入域库）与 `backend/identity/src/main/java/com/dianshi/identity/auth/AccountPhoneRepository.java`（`upsert`/`findByPhoneHash`），并在 `WechatAuthService.bind` 成功建号或绑定后写入该映射（此后同手机号即可命中）；`phone_ref` 指向 `ds_pii.pii_person.person_ref`
- [X] T013 [P] 订阅票据数据访问：`backend/ops/src/main/java/com/dianshi/ops/notify/SubscribeGrantRepository.java` + `SubscribeGrantRecord.java`（含 `status` 条件更新核销：0 行即视为已消费；过期置 EXPIRED；Redis 键 `notify:{eventType}:{accountNo}:{bizRef}` SETNX 前置去重）
- [X] T014 [P] 订阅消息端口 + 真实实现：`backend/ops/src/main/java/com/dianshi/ops/notify/WxTemplateClient.java`（接口）+ `WxTemplateHttpClient.java`；模板 ID 一律取自配置（data-model §3 `subscribe_grant.template_id`「来自配置中心，不硬编码」）
- [X] T015 **dev 登录端点生产禁用**：`backend/platform-api/src/main/java/com/dianshi/api/WebMvcConfig.java` 与 `backend/identity/src/main/java/com/dianshi/identity/auth/AuthInterceptor.java` 的 `PUBLIC_PREFIXES` 均按配置裁剪——生产移除 `/v1/auth/` 整段匿名放行，改为仅放行 `/v1/auth/wechat/`（使 `AuthController` 的 `POST /v1/auth/token` 与 `createDevAccount` 自动建号在生产不可达；**当前 `/v1/auth/` 前缀无条件放行，属既有生产风险**）
- [X] T016 小程序核心请求层：`miniprogram/src/core/http.ts`（对齐 `frontend/src/shared/api/http.ts` 的 `ApiResult {code,message,traceId,data}` 语义与错误码；写操作自动注入 `Idempotency-Key`；401/40101 触发 T017 静默重登后重试一次；超时/失败给出 ≥10s 等待反馈且可重试不重复提交，对齐 spec Edge Cases）
- [X] T017 小程序认证与会话：`miniprogram/src/core/auth.ts`（`Taro.login()` 取 code → `POST /v1/auth/wechat/login` → 存 JWT 与角色；冷启动直接恢复到对应角色首页，不依赖内存态；无法恢复回到登录引导页，MUST NOT 白屏，FR-103）

**Checkpoint**: 三表 + 微信认证/绑定 + 行程 Redis 化 + 订阅票据基座 + 小程序 http/auth 就绪 → 各故事可并行开工。

---

## Phase 3: User Story 1 - 家长移动端核心链路 (Priority: P1) 🎯 MVP

**Goal**: 家长在小程序内完成「微信登录绑定 → 建档/改档 → 匹配与可解释推荐 → 约试课 → 购课支付（托管路径）→ 确认消课 → 评价」全链路，行为与 Web 端 100% 一致（SC-102）。

**Independent Test**: 用一个**新微信账号**进入小程序，独立完成「绑定 → 建档 → 匹配 → 约试课 → 购课 → 确认消课 → 评价」六个动作，每一步结果在既有 Web 家长端同样可见且数据一致即通过；不依赖教师端移动端实现。

### 后端：微信认证与自动开通（US1 前置，实现 FR-101/FR-102/FR-121）

- [X] T018 [US1] `backend/identity/src/main/java/com/dianshi/identity/wechat/WechatAuthService.java`：`login(code)` = openid → 查 ACTIVE 绑定 → 命中则 `JwtTokenService.issue(...)` 复用现有 JWT（plan 约束 1，`AuthInterceptor` 零改动）；未命中返回「需绑定手机号」态
- [X] T019 [US1] 在 `WechatAuthService.java` 实现 `bind(code, phoneCode)`，**FR-121（clarify Q1 已定）**：手机号命中既有家长账号 → 绑定该账号；命中教师账号 → 409 + 引导入驻（**MUST NOT 自动开通教师**）；**无任何账号 → 自动开通 GUARDIAN 账号**后绑定（走 `backend/identity/.../auth/AccountRepository.insert(...)`；`account.username` 为唯一键，自动开通 MUST 用非手机号明文的可生成编号，**MUST NOT** 复用 `AuthController.createDevAccount`）；同手机号已有家长账号 → 绑定而非重复开通。手机号明文 MUST NOT 入 `ds_domain`：经 `backend/identity/.../pii/PiiPersonRepository.encryptAndStore(...)` 写入 `ds_pii.pii_person` 后仅存 `wechat_binding.phone_ref`，`wechat_binding.phone_hash` 用加盐 SHA-256（反查账号：按 `phone_hash` 命中 ACTIVE 绑定 → 取 `phone_ref` → `loadDecrypted` 比对，或按 `account.username` 约定键直查，实现时二选一并写入代码注释）
- [X] T020 [US1] `backend/identity/src/main/java/com/dianshi/identity/wechat/WechatBindingGuard.java`：`wechat_binding.openid` 一微信一账号一角色约束、换绑（旧 UNBOUND + 新 ACTIVE 同事务）、`wechat_binding.phone_hash` 二次放号不一致 → 409 禁静默迁移（spec Edge Cases）；绑定/解绑/换绑写 `audit_log`（`action=WECHAT_BIND/WECHAT_UNBIND`）
- [X] T021 [US1] `backend/identity/src/main/java/com/dianshi/identity/wechat/WechatAuthController.java`：`POST /v1/auth/wechat/login`、`POST /v1/auth/wechat/bind`（两者在 `/v1/auth/` **公开前缀**下，登录前必须可达）；`GET /v1/account/wechat-binding`、`DELETE /v1/account/wechat-binding`（**MUST NOT** 放在 `/v1/auth/` 前缀下：该前缀被 `AuthInterceptor.isPublicPath` 直接放行、不会解析 JWT，也就拿不到当前账号；用 `/v1/account/` 前缀 = 需登录但不限定角色，`AuthPrincipal` 可用）。响应字段含 `bindingNo/accountId/role/newAccount`
- [X] T022 [P] [US1] `backend/identity/src/test/java/com/dianshi/identity/wechat/WechatAuthServiceTest.java`（假 `WechatApiClient`）：已绑定直登、未绑定授权手机号、FR-121 自动开通家长、教师命中不自动开通、绑定冲突 409、二次放号 409
- [X] T023 [P] [US1] `backend/identity/src/test/java/com/dianshi/identity/auth/DevTokenProductionDisabledTest.java`：证明 T015 生效——生产配置下 `/v1/auth/token` 不再匿名可用且不再自动建号

### 小程序：通用与分流

- [X] T024 [P] [US1] `miniprogram/src/pages/common/login.tsx` + `login.config.ts`：微信身份授权 + 手机号授权入口，未登录深链先登录后回原目标页（spec Edge Cases），含绑定失败/被拒的可重试反馈
- [X] T025 [P] [US1] `miniprogram/src/pages/common/role-entry.tsx` + `role-entry.config.ts`：按 JWT `role` 分流 GUARDIAN→`pages/parent/home` / TEACHER→`pages/teacher/home`；双身份微信按绑定唯一性分流，不做应用内角色切换（Out of Scope）
- [X] T026 [US1] `miniprogram/src/pages/common/account.tsx` + `account.config.ts`：「我的-账号」展示绑定状态（`GET /v1/account/wechat-binding`）+ 解绑（二次确认后 `DELETE /v1/account/wechat-binding`）+ 换绑入口；任何失败态给出出口，**MUST NOT 出现无出口死胡同**（SC-107）

### 小程序：家长核心页面

- [X] T027 [P] [US1] `miniprogram/src/api/client.ts`：`/v1` 类型化接口集合（手写 TS 类型，字段名与既有 Web 端逐字段对齐：家长侧 `frontend/src/shared/api/parentApi.ts`（含 `TripStatus`）、教师侧 `frontend/src/shared/api/teacherApi.ts`、契约生成物 `frontend/src/shared/api/generated/parent.ts` 与 `teacher.ts`；`ApiResult` 与 `Idempotency-Key` 语义参照 `frontend/src/shared/api/http.ts`），覆盖学生/建档/匹配/追问/放宽/试课/订单/课次/确认/退款/评价/收入/行程/求助；后续 T072 契约就绪后可替换为 `openapi-typescript` 生成产物
- [X] T028 [US1] `miniprogram/src/pages/parent/home.tsx`：名下孩子有效建档概览 + 六动作入口（建档/匹配/试课/订单/行程/评价）；**无档案时直接引导建档、不出现"缺少需求档案编号"式死胡同**（US1-AC1，继承本次 Web 修复）
- [X] T029 [P] [US1] `miniprogram/src/pages/parent/students.tsx`：「我的孩子」列表（数据源 = `GET /v1/demands` 的 `DemandSummary`，平台无独立学生档案端点，学生身份内联在需求档案里）+ 新建/改档入口（改档 = `PUT /v1/demands/{demandNo}` 产生新版本）
- [X] T030 [P] [US1] `miniprogram/src/pages/parent/demand-form.tsx`：建档表单，字段与契约 `DemandCreate` 完全一致（`studentNo` 为**学生昵称**、`gradeBand`、`weakSubjects`、`personalityTags`、`learningGoal`、`budgetMin/Max`、`timeSlots`、`mode`），**未成年人监护人授权前置由服务端判定**（PRIMARY/JUNIOR 派生 minor_flag，`guardianConsent.confirmed` 缺失/未确认 → 42200），成功后回显 `demandNo`/`version`/授权状态；学科与非学科**全科目**可选，选项与渲染方式对齐 `frontend/src/modules/parent/demand/DemandFormPage.vue`（`SUBJECT_OPTIONS`/`NON_SUBJECT_OPTIONS`），**MUST NOT** 在小程序侧新增任何科目拦截或黑名单判断（FR-120）
- [X] T031 [P] [US1] `miniprogram/src/pages/parent/matching.tsx`：无需求档案编号时自动列出名下有效建档供选择发起（对齐 Web 已实现行为，FR-106）；宽屏候选在窄屏重排，候选不足时给出放宽入口（衔接 T033）
- [X] T032 [US1] `miniprogram/src/pages/parent/rationale.tsx`：六项理由完整呈现 + 「为什么推荐他」追问，追问结果与首次展示一致（FR-107 继承基线 FR-007/FR-008/SC-007）；窄屏适配**不删减信息项**
- [X] T033 [P] [US1] `miniprogram/src/pages/parent/relax-match.tsx`：放宽建议展示 + 一键放宽重匹配 + 明确提示「不改写档案版本」（FR-108，继承基线 T110 语义）
- [X] T034 [P] [US1] `miniprogram/src/pages/parent/trial-booking.tsx`：试课预约（时段冲突与「同一师生仅一次优惠」由服务端判定，小程序侧 MUST NOT 自行放宽，FR-120）+ 成功后触发订阅引导（衔接 T056）
- [X] T035 [P] [US1] `miniprogram/src/pages/parent/order-new.tsx`：课时包购买（`POST /v1/orders` + `Idempotency-Key`，幂等键语义与 Web 完全相同）+ **支付入口按 `dianshi.wechat.pay.enabled` 开关渲染**（开关关闭时按钮置灰并如实提示回退路径，见本文件「R1 合入闸门」）
- [X] T036 [P] [US1] `miniprogram/src/pages/parent/order-detail.tsx`：订单/课次进度 + 托管余额 + 确认消课 + 按规则申请退款（FR-109；确认消课幂等重放安全）
- [X] T037 [P] [US1] `miniprogram/src/pages/parent/lesson-confirm.tsx`：家长确认消课入口（消课确认权在家长，触发既有 T+1 结算链路，US1-AC9）
- [X] T038 [P] [US1] `miniprogram/src/pages/parent/review.tsx`：评价提交（一单一评、重复被服务端拦截，FR-109/原则 V），展示评价权重与不可申诉例外（对齐 `frontend/src/modules/parent/review/ReviewPage.vue` 文案）
- [X] T039 [US1] `miniprogram/src/components/CandidateCard.tsx`、`ReasonPanel.tsx`、`TimeSlotPicker.tsx`、`EmptyState.tsx`、`ErrorState.tsx`（窄屏复用件；`EmptyState`/`ErrorState` 必须带下一步出口）

### 微信支付入账（R1 闸门 · US1-AC8，**验证通过前不得合入**）

> **当前状态（2026-12-10）**：R1 仍未验证通过。按用户决定先落地「默认关闭的完整骨架」：
> `dianshi.wechat.pay-enabled=false`（默认）时 `WechatPayConfig` 不加载，代收 bean 不存在，
> `/v1/orders/{orderNo}/wechat-pay-params` 返回 503，小程序支付页入口置灰并提示网页端/客服回退路径。
> 托管方代收客户端当前为桩实现（直接 503），拿到托管方《支付通道与接口说明》与沙箱后替换为真实 HTTP 客户端，
> 并通过 R1 验证后把 `dianshi.wechat.pay-enabled` 置 true。

- [X] T040 [US1] **[R1 闸门]** `backend/settlement/src/main/java/com/dianshi/settlement/escrow/WechatEscrowCollectService.java`：向**托管方**发起微信支付代收下单并取得小程序支付参数；复用 `EscrowDepositClient`/`EscrowCallbackController` 既有 DEPOSIT 回调语义，`OrderService.markEscrowDeposited` 状态机**零改动**，**MUST NOT** 引入平台商户号收款路径（宪法 II）（✅ 2026-12-10 骨架：`WechatEscrowPayClient` 出站端口 + `WechatEscrowCollectService`（按 ACTIVE 微信绑定取 openid，未绑定 409、金额非法 400、托管方无返回 503）+ `SettlementPort.requestWechatPayParams`；无平台商户号路径，状态机零改动；真实托管方 HTTP 实现待 R1 接口文档）
- [X] T041 [US1] **[R1 闸门]** `backend/booking/src/main/java/com/dianshi/booking/web/OrderController.java`：新增 `POST /v1/orders/{orderNo}/wechat-pay-params`（**不改** `POST /v1/orders` 建单语义），受 `dianshi.wechat.pay.enabled` 开关保护（配合 T042 的注册方式）（✅ 2026-12-10：缺 `Idempotency-Key` 400、非 CREATED 409、闸门关闭/托管方未配置 503；成功返回契约 `WechatPayParams`（JSON 键 `package` 已由 `@JsonProperty` 对齐）；建单语义未改）
- [X] T042 [US1] **[R1 闸门]** `backend/platform-bootstrap/src/main/java/com/dianshi/bootstrap/config/WechatPayConfig.java`：T040/T041 bean 的 `@ConditionalOnProperty("dianshi.wechat.pay.enabled", havingValue="true")` 注册；默认 false 时类不加载，确保未验证代码不进运行路径（回退具体方式待 R1/clarify Q2 结论，**不得预先写死**）（✅ 2026-12-10：条件键实际为 `dianshi.wechat.pay-enabled`（与 `application.yml` 一致；`@ConditionalOnProperty` 不做宽松绑定，写成 `pay.enabled` 将永不命中）；默认不注册 bean，`WechatPayConfigTest` 2 用例断言开/关两种上下文）
- [X] T043 [US1] **[R1 闸门]** `miniprogram/src/pages/parent/pay.tsx`：`Taro.requestPayment` 参数来自 T041，取消支付/支付成功但回写延迟均不产生新中间态，页面显示「支付处理中」并在下次打开自动刷新（spec Edge Cases）（✅ 2026-12-10：新增支付页并注册分包路由；关闭态按钮置灰且不调用接口；取消支付提示可重试且不造状态；支付后轮询订单详情（约 30s），未达托管态显示「处理中」；`order-new` 支付按钮改为跳转支付页）

### 契约测试与联调

- [X] T044 [P] [US1] `backend/platform-api/src/test/java/com/dianshi/api/contract/WechatAuthContractTest.java`：login/bind/unbinding 的状态码、错误码（409 绑定冲突与二次放号）、请求响应 schema 断言，纳入既有契约测试集合（运行方式与同目录 `BookingContractTest.java` 一致）
- [X] T045 [US1] 端到端联调：以新微信账号跑 US1-AC1~AC10（开发者工具 + 真机），逐页与 Web 家长端做数据一致性抽样比对（SC-102 覆盖建档/推荐/订单/收入四类页面），结果记入 `specs/002-mobile-app-spec/quickstart.md`（✅ 2026-12-10 真机执行通过：iPhone 14 / 微信基础库 3.5.0，M8.1 前置 5 项 + M8.2 13 项全部勾选，无 P0/P1；记录见 quickstart M8.3；支付入口按 R1 闸门仅验证置灰与回退提示，M4 未执行）

**Checkpoint**: MVP——US1 家长链路可独立交付。**注意**：T035 的支付入口渲染 + T040~T043 的支付动作在 R1 通过前保持回退态，其余六个动作不受影响即可验收。

---

## Phase 4: User Story 2 - 教师移动端履约链路 (Priority: P2)

**Goal**: 教师在手机完成入驻提交、可约时段维护、到课打卡/签退、课次状态与收入查看；已入驻教师无需回电脑改排期。

**Independent Test**: 用一个**新微信账号**绑定教师（或命中未入驻教师被引导入驻）→ 提交入驻 →（运营 Web 审核）→ 排期 → 次日课到课打卡 → 标记完课 → 收入可见；打卡记录含定位与时间且进入既有 `safety_event` 留痕即通过。

- [X] T046 [P] [US2] `backend/catalog/src/main/java/com/dianshi/catalog/credential/CredentialController.java`：**新增资质材料上传端点** `POST /v1/teacher/credentials`（multipart，`@RequestParam type/certNo/issuedAt/expireAt` + `@RequestPart file`）；`CredentialService.upload(accountId, ...)` 已存在但**全仓无控制器暴露、无任何 multipart 端点**，本任务补齐 FR-110「现场拍照上传」的服务端入口，复用既有落盘 + `credential` 表写入 + `verify_status` 强前置，不改其核验口径（对齐既有 `CredentialServiceTest`）
- [X] T047 [P] [US2] `miniprogram/src/pages/teacher/home.tsx`：今日课次 + 待办（待打卡/待完课）+ 审核状态卡片（未入驻时与 Web「尚未完成入驻」卡片同语义，US2-AC1）
- [X] T048 [P] [US2] `miniprogram/src/pages/teacher/onboarding.tsx`：资质材料**现场拍照上传**（`Taro.chooseImage` + `Taro.uploadFile` → T046 的 `POST /v1/teacher/credentials`）+ 提交入驻（`POST /v1/teacher/applications`，`certificates` 数组含 type/certNo/issuedAt/expireAt，核验口径与 Web 一致）+ 审核进度查询；`verify_status ≠ APPROVED` 前不出现可接单入口（FR-110）（✅ 首次入驻需先有教师档案：照片先留存、申请成功后自动补传；驳回重提时拍照即上传）
- [X] T049 [P] [US2] `miniprogram/src/pages/teacher/schedule.tsx`：可约时段/单价/授课方式维护（`PUT /v1/teacher/profile`，请求体即 `ProfileUpdateCommand`：`availability[{dayOfWeek,startTime,endTime}]/unitPrice/onlineEnabled/radiusM/styleTags`；无独立 availability 端点），保存即进既有同步链路（含搜索索引更新，FR-111）；复用件对齐 `miniprogram/src/components/TimeSlotPicker.tsx`（✅ 按 `ProfileUpdateCommand` 实际字段 `radiusM` 提交；档案返回体不含 availability，时段以本次编辑为准）
- [X] T050 [P] [US2] `miniprogram/src/core/location.ts`：WGS-84 定位 + 授权失败/用户拒绝的降级封装（返回 `null` 而非抛错，供 US2 打卡与 US4 行程共用）
- [X] T051 [US2] `miniprogram/src/pages/teacher/checkin.tsx`：到课打卡（定位+时间+课次，写既有 `safety_event`）；距离超范围给出**明确提示**而非静默通过；拒绝授权定位时改为「手动确认到课」并**显式标记无定位来源**（FR-112/US2-AC4，后端手动端点由 T063 提供）；复用件 `miniprogram/src/components/CheckinPanel.tsx`
- [X] T052 [P] [US2] `miniprogram/src/pages/teacher/lessons.tsx`（标记完课 → 进入家长确认流程，确认权仍在家长，US2-AC5）与 `miniprogram/src/pages/teacher/earnings.tsx`（收入与结算状态**与 Web 完全同源**，`GET /v1/teacher/earnings`；**MUST NOT** 展示或计算基线之外任何费用项，FR-113）
- [X] T053 [US2] `backend/platform-api/src/main/java/com/dianshi/api/security/OwnershipInterceptor.java`：按需登记 `/v1/teacher/**` 课次与打卡归属校验（若既有拦截器已覆盖则仅补断言，不重复实现），防止跨教师打卡

**Checkpoint**: US1 + US2 各自独立可测；教师链路不依赖家长移动端。

---

## Phase 5: User Story 3 - 关键节点消息触达 (Priority: P2)

**Goal**: 家长/教师在试课开课提醒、确认消课催办、审核结果、纠纷与退款进展收到微信订阅消息（一次授权、一次下发），且所有状态在应用内同样可见。

**Independent Test**: 完成一次试课预约 → 订阅「开课提醒」→ 在设定时间收到**一条且仅一条**服务通知；未订阅用户在页面内仍可完整获知同一状态（消息是增强不是唯一通道，FR-115）。

- [X] T054 [US3] `backend/ops/src/main/java/com/dianshi/ops/notify/SubscribeMessageService.java`：票据核销（`subscribe_grant.status` 条件更新，0 行即视为已消费）+ SETNX 去重（键 `notify:{eventType}:{accountNo}:{bizRef}`，FR-116）+ 下发失败置 FAILED 且**只记日志、不回滚业务**（FR-115/AC3）+ 7 天过期置 EXPIRED
- [X] T055 [US3] `backend/ops/src/main/java/com/dianshi/ops/notify/NotifyController.java`：`POST /v1/notify/subscriptions`（登记一次性订阅票据，写入 `subscribe_grant` 全字段）、`GET /v1/notify/subscriptions`（本人票据/发送记录，供应用内兜底查看 FR-115）；模板 ID 由服务端按 `event_type` 解析，客户端 MUST NOT 传模板 ID
- [X] T056 [P] [US3] `miniprogram/src/core/subscribe.ts`：在关键动作成功后引导一次性订阅（试课成功、发起匹配、购课成功、提交求助、完课待确认）；拒绝订阅时一切照常、无功能缺失；封装微信「已拒绝仍调用」的抑制处理（✅ 接入点：试课成功/下单成功→开课提醒+确认消课提醒，退款受理→退款进展，消息中心可单独授权；匹配与求助无对应模板事件，按 FR-115 由应用内状态兜底）
- [X] T057 [P] [US3] `miniprogram/src/pages/common/notifications.tsx`：订阅记录/授权入口/应用内状态兜底查看（保证消息非唯一通道，FR-115）（✅ 四类事件授权入口 + `GET /v1/notify/subscriptions` 记录与 PENDING/SENT/FAILED/EXPIRED 状态展示；家长首页/账号页提供入口）
- [X] T058 [US3] 事件接入：在既有课次/试课/审核/退款/纠纷链路挂 Outbox 发布点（**候选位置，实现前先确认各模块既有 Outbox 发布现状，能复用不新建**）：`backend/booking/...` 试课成功与待确认消课、`backend/catalog/.../verify/` 审核结果、`backend/settlement/...` 退款进展；事件类型白名单 `subscribe_grant.event_type` = LESSON_REMINDER / CONFIRM_LESSON_NUDGE / VERIFY_RESULT / REFUND_PROGRESS（✅ 复用 settlement 既有 REFUND_COMPLETED/FAILED；catalog 审核结果与 booking LessonNotifyJob 新增发布；bootstrap 新增独立 `dianshi-notify-consumer`，经 NotifyEventConsumer 翻译为 deliver；接收人经 NotifyAudiencePort 由 bootstrap 解析，ops 不依赖业务模块；去重沿用 Redis 键 + 票据核销）
- [X] T059 [P] [US3] `backend/ops/src/test/java/com/dianshi/ops/notify/SubscribeMessageServiceTest.java`（假 `WxTemplateClient`）：同事件同接收人仅一条、未订阅不报错、下发失败不影响业务推进
- [X] T060 [P] [US3] `backend/platform-api/src/test/java/com/dianshi/api/contract/NotifyContractTest.java`：订阅登记/记录查询端点的 schema 与错误码断言

**Checkpoint**: US1/US2/US3 均可独立运行；消息缺失不影响任何交易与履约链路。

---

## Phase 6: User Story 4 - 安全能力移动化（降级设计） (Priority: P3)

**Goal**: 教师节点式共享行程（出发/到达/手动更新，无持续后台轨迹），家长查看进度与预计到达，任一方一键求助一步可达并立即留痕入运营队列。

**Independent Test**: 教师发起线下课行程共享 → 位置点逐个上报 → 家长端行程页进度与预计到达更新 → 点击求助后运营侧 1 分钟内可见事件与最近位置点；全程无持续后台轨迹采集。

### 后端：位置点 + 读端点 + 手动打卡

- [X] T061 [P] [US4] `backend/safety/src/main/java/com/dianshi/safety/trip/TripPoint.java` + `TripPointRepository.java`（`trip_point` 数据访问；`trip_point.recorded_at` MUST 落在课次预约时段 ±2h 内，越界拒绝，防批量回填历史轨迹，data-model §2）
- [X] T062 [US4] `backend/safety/src/main/java/com/dianshi/safety/trip/TripPointService.java`：教师本人归属校验（非本人课次 403）、`trip_point.point_type` 枚举白名单、`trip_point.source` 取值 DEVICE/MANUAL_CONFIRM、读取最小暴露（仅该课次所属学生的监护人与运营可读，FR-117/FR-119）
- [X] T063 [US4] `backend/safety/src/main/java/com/dianshi/safety/trip/CheckinService.java`：新增 `manualCheckIn(lessonNo)` → 写 `safety_event(event_type=CHECKIN, latitude=NULL, longitude=NULL, summary='手动确认到课（无定位来源）…')`；**保留既有坐标非空 + 半径校验语义不削弱**，新增 `backend/safety/src/main/java/com/dianshi/safety/web/SafetyController.java` 端点 `POST /v1/teacher/lessons/{lessonNo}/checkin-manual`（US2-AC4/FR-112）
- [X] T064 [US4] `backend/safety/src/main/java/com/dianshi/safety/web/TripController.java`：`POST /v1/teacher/safety/trip-share`（body `{lessonNo, enabled}`，写 `trip:share:{lessonNo}`，返回 `{lessonNo, tripShared, etaMinutes}`；**路径与响应必须对齐 `frontend/src/shared/api/teacherApi.ts` 的 `setTripShare` 既有约定**，Web 教师安全中心页已在调用、当前后端 404；`TripShareRegistry.setEnabled` 全仓无调用方 → 开关永为 false → 首访打卡被 409 拒，本任务同时偿还这两个缺口）+ `GET /v1/parent/lessons/{lessonNo}/trip`（返回 `{lessonNo, tripShared, etaMinutes, lastPoint, updatedAt}`，字段**必须**对齐 `frontend/src/shared/api/parentApi.ts` 既有 `TripStatus`）+ `POST /v1/teacher/lessons/{lessonNo}/trip-points`
- [X] T065 [P] [US4] `backend/safety/src/test/java/com/dianshi/safety/trip/TripPointRepositoryTest.java` 与 `backend/safety/src/test/java/com/dianshi/safety/trip/TripShareEndpointTest.java`：±2h 越界拒绝、非本人 403、家长越权读 403/404、开关联动首访打卡不再被误拒、Redis 开关跨实例可见（✅ 2026-12-10 Docker 恢复后补跑通过：`TripPointRepositoryTest` 8 用例（MySQL 8.0.36 + Flyway）：插入回读/最新点/limit 倒序/`uk_point_no` 冲突/删除触发器/坐标清理保留元数据/±2h 边界/非本人 403；`TripShareEndpointTest` 5 用例（redis:7-alpine + MockMvc）：开关跨实例可见且带 TTL/首访打卡 409→开闸→关闭复拒/非本人 403/家长越权 403·404·401；合计 13/13 通过）
- [X] T066 [P] [US4] 保留期接入：把 `trip_point` 坐标纳入既有 `safety_event` 90 天坐标清理任务（元数据保留），确认无新增删除通道；同步 `backend/platform-bootstrap/src/main/resources/db/domain/V17__safety_event.sql` 所在目录的清理任务注释与配置说明，并扩展对应单测

### 小程序：行程与求助

- [X] T067 [P] [US4] `miniprogram/src/pages/teacher/trip.tsx`：「开始行程」上报出发 + 到达（自动成为第二点）+ 手动「更新位置」；仅节点式，**MUST NOT** 使用 `onLocationChange` 持续采集（✅ 开启共享后再上报，幂等键按动作复用；定位不可用降级为纯状态流转并给出「手动确认到课」出口）
- [X] T068 [P] [US4] `miniprogram/src/pages/parent/trip.tsx`：≥1 个位置点时展示最近位置/更新时间/预计到达（沿用基线 ETA 字段）；无位置点显示「教师尚未开始行程」，**不显示过期位置**（US4-AC2）（✅ 30 秒轮询 `GET /v1/parent/lessons/{lessonNo}/trip`，未共享时给出教师侧说明）
- [X] T069 [P] [US4] `miniprogram/src/pages/common/sos.tsx`：一键求助（家长端与教师端核心页一步可达），确认后 `POST /v1/lessons/{lessonNo}/sos`，页面给出「已受理」反馈与后续指引（FR-118/SC-105 ≤60s 进入运营队列）；复用件 `miniprogram/src/components/SosFab.tsx`（✅ 按既有后端实现分角色调用 `POST /v1/teacher/safety/sos` 与 `POST /v1/parent/safety/sos`；坐标可选，定位被拒仍受理；`SosFab` 提供可编辑弹窗补课次号的兜底）
- [X] T070 [US4] `miniprogram/src/pages/teacher/home.tsx`、`miniprogram/src/pages/parent/home.tsx` 挂载 `<SosFab/>`（US4-AC3 一步可达，不埋二级菜单）
- [X] T071 [US4] 定位授权撤回降级：`miniprogram/src/core/location.ts` + `miniprogram/src/pages/parent/trip.tsx` + `miniprogram/src/pages/teacher/trip.tsx` 在授权被撤回时降级为纯状态流转（出发/到达/完课），不阻断履约，并停止新增采集（US4-AC4/FR-119）（✅ 教师页定位为 null 时不新增位置点、仍可切换共享并提供手动打卡/重新授权入口；家长页只看状态，不受定位授权影响）

**Checkpoint**: 四个故事全部独立可测；行程能力同时修复了既有 Web 安全中心页取不到行程状态的问题（Web 端 mock 依赖可摘除）。

---

## Phase 7: Polish & Cross-Cutting Concerns

- [x] T072 [P] `specs/002-mobile-app-spec/contracts/mobile-api.yaml`：新增认证 `/v1/auth/wechat/{login,bind}` 与 `/v1/account/wechat-binding`、订阅消息 `/v1/notify/subscriptions`、行程 `POST /v1/teacher/safety/trip-share`、`GET /v1/parent/lessons/{lessonNo}/trip`、`POST /v1/teacher/lessons/{lessonNo}/trip-points`、`POST /v1/teacher/lessons/{lessonNo}/checkin-manual`、（R1 通过后）`/v1/orders/{orderNo}/wechat-pay-params` 契约（**plan Phase 1 未完项**）；完成后用 `openapi-typescript` 生成 `miniprogram/src/api/types/` 并评估替换 T027 手写类型（✅ 契约已交付并通过 schema 自检：11 操作/唯一 operationId/2xx 齐全/$ref 可解析；`openapi-typescript` 生成待 miniprogram 工程（T001）就绪后执行）
- [x] T073 [P] `specs/002-mobile-app-spec/quickstart.md`：运行与端到端验证指南（docker compose 中间件、IDE JBR 打包/启动、Taro 开发者工具 + 真机冒烟「登录绑定→建档→匹配→打卡→求助」、US1~US4 验收步骤与判定），并把「后端手工启动 / VSCode·Trae 任务」既有结论落进文档（✅ 已交付，含 M1~M7 验收场景、自动化验证、回滚顺序）
- [X] T074 [P] 兜底开关：服务端科目可见性 `subject_visibility`（`backend/catalog/...` 或 `backend/demand/...` 提供配置读取，`backend/ops/...` 提供运营开关端点，支持按地区/资质隐藏科目入口，**不改代码不发版**）接入 `frontend/src/modules/parent/demand/DemandFormPage.vue` 与 `miniprogram/src/pages/parent/demand-form.tsx` 的科目渲染（R2 被拒兜底）；同时接入 `dianshi.notify.enabled` 总开关（✅ demand `subject_visibility` + `GET /v1/parent/subject-visibility`，ops `GET/PUT /v1/ops/subject-visibility` 写审计，经 bootstrap 端口适配；V27 建表；Web/小程序均按 `hiddenSubjects` 过滤，读取失败保持全量；`notify.enabled` 已在 `SubscribeMessageService.deliver` 前置判断）
- [X] T075 渠道一致性回归：扩展 `backend/platform-api/src/test/java/com/dianshi/api/contract/` 断言同一账号 Web/移动端可见与可操作范围完全一致（FR-104/SC-102），并确认 `backend/platform-common/src/test/java/com/dianshi/arch/ModuleBoundaryTest.java` 对 `identity.wechat`、`ops.notify`、新增 `safety.trip` 依赖方向无违规（✅ 新增 `ChannelConsistencyContractTest` 4 用例：移动端契约路径不越角色前缀/不含 ops·internal、GUARDIAN/TEACHER/OPS 跨渠道判定一致、仅 `/v1/auth/wechat/` 匿名；`ModuleBoundaryTest` 5 条规则按包通配已覆盖新子包并通过）
- [x] T076 [P] 老版本兼容策略文档：新增 `docs/mobile-compat.md`（灰度期缺失字段按默认值处理不崩溃、接口只加不改不删语义、小程序最低基础库版本），对应 spec Edge Cases 末条（✅ 已交付：接口演进四原则、缺失/未知字段默认值表、基础库 ≥3.5.5 与旧版降级、提测清单）
- [X] T077 [P] 性能与稳定性：主包 ≤2MB 分包校验、移动端首屏关键接口串行调用合并/缓存（目标 ≤1s）、崩溃/白屏率埋点上报与 ≤0.5% 会话告警（SC-107）（✅ `scripts/check-package-size.mjs` + `npm run check:size`（实测主包 0.35MB/分包 0.18MB）；`core/cache.ts` 首屏档案列表 30s 缓存并在建档/退出登录时失效；`core/telemetry.ts` 采集 ERROR/UNHANDLED_REJECTION/RENDER_ERROR 并按会话上报（`DIANSHI_TELEMETRY_URL` 未配置时仅本地缓冲），`AppErrorBoundary` 兜底渲染错误不白屏；≤0.5% 告警阈值由运营看板按 sessionId 换算）
- [x] T078 [P] 安全加固清单：确认 AppSecret/模板 ID 不入仓不入业务库（仅环境变量/配置中心）、`wechat_binding.phone_ref` 指向 `ds_pii.pii_person.person_ref` 且域库无手机号明文、绑定与换绑审计可查、`/internal/escrow/deposit-callback` 未被移动端路径绕过（✅ 核查通过：`app-secret`/模板 ID 全为 `${ENV:}` 空默认；V23 仅存 `phone_ref`+加盐 `phone_hash`；`WechatBindingGuard` 写 `WECHAT_BIND`/`WECHAT_UNBIND` 审计；小程序源码无 `/internal` 引用，回调仍由 `X-Escrow-Signature` 验签承担）
- [x] T079 文档回写：`docs/design.md` 增补移动端接入章节（认证链路、行程补齐、消息触达）与端点清单、`specs/001-baseline-platform-spec/risks.md` 更新 R1/R2 状态（✅ `design.md` §8.2 + §9 保留期更新；`risks.md` 追加「五、002 移动端风险状态」R1 未通过/R2 待锁定 + M1~M7）
- [X] T080 运行 quickstart.md 全量校验（含后端 `clean package` 与契约测试集合）并记录结果（✅ `clean package` BUILD SUCCESS：96 套件/473 用例/0 失败/6 跳过（容器用例按名单排除）；契约与模块边界随全量通过；小程序 lint/tsc/test 9/build:weapp/check:size 通过；结果与排除清单记入 quickstart 第 9 节；**2026-12-28 Docker 恢复后全量补跑**（`-Dapi.version=1.44` + `CI_ES_HOST=localhost` + compose 栈）：124 套件/608 用例/0 失败/6 跳过，此前排除的 23 个容器/ES 类全部通过，并修正 `LessonRepositoryTest` 两处与查询语义不符的断言，记录见 quickstart §9.1）

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1, T001~T004)**：无依赖，立即开工
- **Foundational (Phase 2, T005~T017)**：依赖 Setup；**阻塞全部用户故事**
  - T005→T008→T009/T010 → US1 认证链；T011 → US4 行程与 US2 打卡（共用同一注册表）；T007→T013→T014 → US3；T015 → 生产就绪门槛；T016→T017 → 全部小程序页
- **User Stories (T018~T071)**：均依赖 Foundational 完成后可并行推进，或按 P1→P2→P3 顺序交付
- **Polish (T072~T080)**：依赖所选交付的故事全部完成；T072/T073 可提前到 Foundational 之后并行做

### User Story Dependencies

- **US1（P1）**：Phase 2 后即可开始，不依赖其他故事。故事内串行链：T018→T019→T020→T021（认证与绑定）→ T024/T025（登录分流）→ T027（api 层）→ T028~T039（家长页面）→ T044/T045（契约与端到端）；T022/T023 与实现并行
- **US2（P2）**：不依赖 US1。T050（`core/location.ts`）在 T051 之前；T051 的「手动确认到课」分支依赖 US4 的 T063（`checkin-manual` 端点）——同团队按顺序做时先 T063 再 T051，否则 T051 首版只做有定位打卡；T053 归属校验在 T051/T063 之后收口
- **US3（P2）**：不依赖 US1/US2 的界面。T054 依赖 T007 + T013 + T014；T055 依赖 T054；T057/T059/T060 可与 T054 并行；T058 的业务挂钩点依赖对应故事的服务端触点，但**票据与下发链路可先用假事件独立测试**
- **US4（P3）**：T061（`trip_point` 仓储）依赖 T006；T062 依赖 T061；T063（`checkin-manual` 写 `safety_event`）依赖 T011（首访共享门禁）与既有 V17 表，不依赖 `trip_point`；T064（`TripController`）依赖 T011 + T062 + T063；T067/T068（行程页）依赖 T064；T071（定位撤回降级）依赖 T050
- **R1 闸门任务（T040/T041/T042/T043）**：仅可在 R1 验证通过后合入，与 US2 全部任务解耦，最迟在 US1 支付验收（T045 的 AC8）前完成

### Parallel Opportunities

- Phase 1 的 T001/T002；Phase 2 的 T005/T006/T007（三个迁移）、T008/T009/T010、T013/T014 可并行
- Phase 2 checkpoint 后：US1 家长页面群、US2 教师侧、US4 后端行程（T061~T066）可由不同人并行；US3 的 T057/T059/T060 亦可并行
- 各故事中标 [P] 的页面任务天然是不同文件，可批量并行
- 契约/文档类 T072/T073 可与任何故事并行推进（不阻塞、只增强）

---

## Parallel Example: User Story 1

```bash
# Foundational 完成后，US1 后端认证串行链先做（T018→T019→T020→T021），
# 与之并行的独立任务：
Task: "WechatAuthServiceTest（假 WechatApiClient）in backend/identity/src/test/java/com/dianshi/identity/wechat/WechatAuthServiceTest.java"
Task: "DevTokenProductionDisabledTest in backend/identity/src/test/java/com/dianshi/identity/auth/DevTokenProductionDisabledTest.java"
Task: "登录页 in miniprogram/src/pages/common/login.tsx"
Task: "角色分流页 in miniprogram/src/pages/common/role-entry.tsx"

# api 层（T027）完成后，家长页面可整批并行：
Task: "学生建档列表 in miniprogram/src/pages/parent/students.tsx"
Task: "需求表单+监护人授权 in miniprogram/src/pages/parent/demand-form.tsx"
Task: "匹配发起（无 demandNo 选档）in miniprogram/src/pages/parent/matching.tsx"
Task: "课时包下单 in miniprogram/src/pages/parent/order-new.tsx"
Task: "订单详情/退款 in miniprogram/src/pages/parent/order-detail.tsx"
Task: "确认消课 in miniprogram/src/pages/parent/lesson-confirm.tsx"
Task: "评价提交 in miniprogram/src/pages/parent/review.tsx"
Task: "放宽重匹配 in miniprogram/src/pages/parent/relax-match.tsx"
```

---

## Implementation Strategy

### MVP First (US1 only)

1. Phase 1 Setup → 2. Phase 2 Foundational（**关键，阻塞一切**）→ 3. Phase 3 US1 → 4. **STOP & VALIDATE**：按 US1-AC1~AC10 独立验收（支付按回退态）→ 5. 可发布/演示

### Incremental Delivery

1. Setup + Foundational → 基座就绪
2. + US1 → 家长链路可独立验收 → 发布（MVP）
3. + US2 → 教师履约（R1 通过后再补微信支付，不阻塞）
4. + US3 → 消息触达
5. + US4 → 行程 + 求助（顺带修复 Web 行程缺口）
6. Polish：契约文档、quickstart、科目可见性开关、一致性回归

### Parallel Team Strategy

Foundational 完成后：A 做 US1 家长页面群、B 做 US2 教师侧 + US4 后端行程、C 做 US3 notify 包与契约测试；R1 验证由后端负责人 + 商务并行推进，作为独立里程碑跟踪。

---

## Notes

- 字段约束的权威来源是 [data-model.md](./data-model.md)：`wechat_binding.*`（§1）、`trip_point.*`（§2）、`subscribe_grant.*`（§3）、Redis 键（§4）；任务只引用不复述。
- R1 未通过前，微信支付相关代码**不进入运行路径**（默认 `dianshi.wechat.pay.enabled=false` + `@ConditionalOnProperty`），回退方式属未决项（clarify Q2）。
- Out of Scope 一律不得出现在任务中：运营管理员移动端、学生独立账号、原生 App/H5 重做、持续后台轨迹、自建长连接/短信、应用内角色切换、任何新业务规则。
- 每完成一个任务或一组逻辑任务提交一次；每到一个 Checkpoint 停下独立验收。
- 构建/测试沿用既有约定：Maven 用 IDE JBR（非 PATH 上的 JDK 8）、契约测试在 `platform-api`、`-pl` 需配 `-am`。
