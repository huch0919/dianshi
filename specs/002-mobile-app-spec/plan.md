# Implementation Plan: 点师移动端（微信小程序）—— 教师与家长双角色 App

**Branch**: `002-mobile-app-spec` | **Date**: 2026-12-08 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `/specs/002-mobile-app-spec/spec.md`

## Summary

在既有 Spring Boot 单体后端（`/v1` 契约、渠道无关的 JWT 鉴权、第三方托管资金、`safety_event`
留痕）之上，新增一个 **Taro 微信小程序**（单 App、按账号角色进入家长或教师界面），覆盖家长核心
链路（P1）、教师履约链路（P2）、订阅消息触达（P2）、安全能力移动化降级（P3）。

移动端**不新增业务规则**：匹配、资金、评价、积分、合规全部复用服务端。本特性真正的工程增量集中在
四处：① 微信身份认证与账号绑定（OpenID + 手机号 → 复用现有 JWT）；② 微信支付入账与第三方托管
红线的对接（**首版最大风险，见 research R1**）；③ 订阅消息下发（一次授权一次下发）；④ 行程/打卡
移动化（把现有内存态 `TripShareRegistry` 外置为 Redis，新增节点式位置点持久化）。

技术选型：小程序用 Taro 4 + React（与既有 `TRAE-generate-mini-app` 能力一致）；后端在 `identity`
新增 `wechat` 认证子包、在 `ops`/新增 `notify` 能力接订阅消息、在 `safety` 扩展行程位置点；
资金路径严格经现有 `EscrowCallbackController` 的 DEPOSIT 回调语义，绝不引入平台自有资金池。

## Technical Context

**Language/Version**:
- 后端：Java 17（不变，Spring Boot 3.3.5，Maven 多模块）
- 小程序：TypeScript 5.x + React 18（Taro 4.x），构建目标 `weapp`

**Primary Dependencies**:
- 后端复用：Spring Web、Spring Data Redis（订阅消息/行程状态/绑定缓存）、JdbcTemplate（既有
  `wechat_binding`/`trip_point` 落库）、`IdempotencyEngine`、RocketMQ Outbox（消息驱动）
- 后端新增：微信服务端 SDK（`code2Session`、`getPhoneNumber`、订阅消息发送）——封装在 `identity.wechat`
  与 `notify`，用接口隔离，测试期用假实现
- 小程序：`@tarojs/*`、现有 `frontend` 的 API 类型可通过 `openapi-typescript` 从契约再生成复用

**Storage**: 复用三库（`ds_domain` 新增 `wechat_binding`、`account_phone`、`trip_point`、`subscribe_grant`；PII 敏感项仍入 `ds_pii`）。
微信 AppSecret/订阅模板 ID 走配置中心/环境变量，MUST NOT 入库明文（宪法「密钥不入业务库」）。

**Testing**:
- 后端：JUnit 5 + Mockito（与既有模块一致）；微信调用以端口接口 + 假实现覆盖，不连真机；
  新增契约测试进 `platform-api`（`WechatAuthContractTest`/`NotifyContractTest`）
- 小程序：`@tarojs/test-utils`（组件逻辑）+ 手工 quickstart（真机/开发者工具，见 quickstart.md）

**Target Platform**: 微信小程序（基础库 ≥3.x），iOS/Android 微信客户端；服务端不变。

**Project Type**: Web-service（既有）+ **mobile-app**（新增小程序端）——多端共存，单一后端。

**Performance Goals**:
- 移动端关键页首屏数据 ≤1s（继承 Web 端体验预期）；订阅消息从业务事件到下发 ≤30s
- 行程位置点写入 p95 ≤300ms；`code2Session` 换取 openid 在微信侧，客户端登录态恢复 ≤2s

**Constraints**:
- **资金红线（宪法 II）**：课时费只能进第三方托管；微信支付入账 MUST 经托管方渠道或其代收能力，
  平台自身商户号收款进自有账户的路径被禁止——此约束直接决定 R1 的验证与回退方案
- 小程序约束：无后台持续定位（需专项类目）、订阅消息「一次授权一次下发」、包体 ≤2MB（主包）
- 鉴权：MUST 复用现有 `AuthInterceptor` 的角色前缀强制（`/v1/demands`→GUARDIAN 等），移动端不得放宽

**Scale/Scope**: MVP——家长 12 页 + 教师 8 页 + 通用 4 页 ≈ **24 屏**；后端新增 4 张表
（`wechat_binding`/`account_phone`/`trip_point`/`subscribe_grant`）、
6–8 个新端点、1 个 notify 能力包；不含运营移动端、不含原生 App、不含实时轨迹。

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

依据 `.specify/memory/constitution.md` **v3.0.0**（原则 VIII 已于同日重写为「学科+非学科全科目受理」）：

| 原则 | 计划落实方式 | 结论 |
|---|---|---|
| I 平台定位边界 | 移动端零新增业务端点语义，复用 `/v1` 契约；不引入排课/雇佣/提分承诺；承诺词表沿用 CI 扫描 | PASS |
| II 资金红线 | 支付仅新增「微信→托管」通道，收款主体仍为第三方托管，订单状态机复用 `CREATED→PAID→IN_ESCROW`（`OrderService.markEscrowDeposited` 不变）；通道不可用则回退，绝不建平台资金旁路 | PASS（附 R1 验证门槛） |
| III 排序不可售卖 | 候选/排序完全由服务端 `matching` 给出，移动端只渲染 | PASS |
| IV 可解释推荐 | 六项理由/追问一致性原样呈现（FR-107），窄屏不删信息项 | PASS |
| V 评价真实性 | 评价走同一 `reputation` 链路，一单一评约束不因渠道变化 | PASS |
| VI 积分不可变现 | 移动端不含积分兑换玩法 | PASS |
| VII 教师数据主权 | 收入/导出同源；本特性不含导出端点 | PASS |
| VIII 合规边界 | 全科目受理不因渠道收窄；`verify_status=APPROVED` 强前置保留；未成年人代管+guardianConsent 继承；位置/打卡遵循同保留期与撤回即停止采集（FR-117~119） | PASS |

**Gate 结果**：8 条原则均 PASS，无需 Complexity Tracking 例外。唯一带门槛的是 II —— R1 未通过前，
支付相关实现（订单页「微信支付」按钮）**不得合入主干**，按 research 的开关策略降级为回退态。

## Project Structure

### Documentation (this feature)

```text
specs/002-mobile-app-spec/
├── plan.md              # 本文件
├── research.md          # Phase 0：技术决策 + R1/R2 风险验证方案
├── data-model.md        # Phase 1：wechat_binding / trip_point / 订阅授权 等新增实体
├── quickstart.md        # Phase 1：端到端验证与运行指南
├── contracts/           # Phase 1：mobile-api.yaml（微信认证/绑定/订阅消息/行程位置点）
│   └── mobile-api.yaml
└── checklists/
    └── requirements.md  # 规格质量清单（已在 specify 阶段产出）
```

### Source Code (repository root)

新增小程序工程，后端在既有模块内扩包（不新增顶层模块，降低复杂度，符合宪法「小步变更」）：

```text
miniprogram/                     # 新增：Taro 小程序工程（与 frontend/ 平级）
├── config/                      # Taro 构建配置（weapp）
├── src/
│   ├── app.ts / app.config.ts
│   ├── core/                    # 请求封装、微信登录、token 存储、订阅消息授权
│   │   ├── http.ts              # 复用 ApiResult 解析 + Idempotency-Key 注入
│   │   ├── auth.ts              # wx.login → 后端 /v1/auth/wechat/login → JWT
│   │   └── subscribe.ts         # 订阅消息一次性授权封装
│   ├── api/                     # 由 contracts 生成的类型化接口（复用后端契约）
│   ├── pages/
│   │   ├── common/              # 登录/绑定、角色分流、我的-账号(换绑)
│   │   ├── parent/              # 建档/匹配结果/理由/试课/下单/支付/订单详情/确认消课/评价/行程
│   │   └── teacher/             # 入驻/排期/今日课/到课打卡/行程共享/收入/求助
│   └── components/              # 候选卡片、理由面板、时段选择、打卡面板
└── project.config.json          # 微信 AppID 等（AppID 走环境变量注入，不硬编码密钥）

backend/identity/.../wechat/     # 新增子包：微信服务端对接
├── WechatApiClient.java         # code2Session / getPhoneNumber（端口 + 真实/假实现）
├── WechatAuthService.java       # openid→绑定查找→签发 JWT（复用 JwtTokenService）
├── WechatBindingRepository.java # ds_domain.wechat_binding
└── WechatAuthController.java    # POST /v1/auth/wechat/{login,bind,unbind}

backend/safety/.../trip/         # 扩展：内存态行程 → 外置 + 位置点
├── TripShareRegistry.java       # 改造为 Redis 实现（T082 已有 Redis 依赖）
└── TripPoint*.java              # 新增：节点式位置点 落库 trip_point + 归属/保留校验

backend/notify/                   # 新增能力包（并入 ops 或独立轻量包，视 tasks 定）
├── SubscribeMessageService.java # 模板下发、一次性授权票据消费、去重(FR-116)
├── WxTemplateClient.java        # 微信订阅消息 API（端口 + 假实现）
└── (事件消费) 由 Outbox/审计事件驱动，状态仍可在页面查看(FR-115)

specs/001-baseline-platform-spec/contracts/   # 既有契约不变，新增契约见本特性 contracts/
```

**Structure Decision**: 采用「移动 App + 复用后端」结构。小程序独立于 `frontend`（Web SPA 继续保留，
两者共用同一后端契约与同一 `AuthInterceptor`）。后端改动以「扩包」而非「加 Maven 模块」为主，
新增能力（wechat 认证、订阅消息、行程位置点）落在语义最贴近的既有模块内，避免模块膨胀。

## Complexity Tracking

> 无宪法违规需要例外说明（Gate 全部 PASS）。下表记录**主动砍掉的复杂度**（YAGNI）：

| 被拒绝的复杂度 | 为何拒绝 | 采用的更简方案 |
|---|---|---|
| 自建长连接推送服务 | 渠道订阅消息已覆盖关键触达，长连接需额外运维 | 订阅消息一次性下发 + 应用内状态页兜底 |
| 实时轨迹采集（后台持续定位） | 平台需专项类目审批 + 耗电，首版风险高 | 节点式位置点（出发/到达/手动），US4 降级设计 |
| 应用内双角色切换 | 基线账号模型一账号一角色，改动波及鉴权 | 一微信一账号一角色，换绑走留痕流程（FR-102） |
| 为移动端新增业务端点 | 违反 FR-120 且造成双份业务规则 | 完全复用 `/v1`，仅新增认证/绑定/订阅/位置点端点 |
| 新增顶层 Maven 模块承载 notify | 单体部署下模块成本 > 收益 | notify 作为 ops 内子包或轻量包，tasks 阶段定 |

## 关键设计约束（供 tasks 阶段遵循）

1. **认证复用 JWT**：微信登录/绑定成功后签发的仍是 `JwtTokenService.issue(...)` 的 token，
   因此 `AuthInterceptor` 与所有 `/v1/**` 角色前缀校验零改动。dev 端点 `/v1/auth/token` 生产 MUST 关闭
   （`application-prod` 中禁用该 Controller 或加开关）。
2. **支付的合入闸门**：`POST /v1/orders` 现有语义是「建单→托管建账→等 DEPOSIT 回调」。微信接入的
   正确姿势是新增「发起托管代收」步骤（调托管方，拿到小程序支付参数），**MUST NOT** 让微信支付直接
   把款收到平台商户号。此步骤在 R1 验证通过前以特性开关 `dianshi.wechat.pay.enabled=false` 关闭，
   前端按钮置灰并提示走既有支付路径。
3. **行程状态外置**：现有 `TripShareRegistry` 是内存 `ConcurrentHashMap`，重启即失、多实例不共享——
   移动端「家长查行程」依赖它，MUST 先迁 Redis（`trip:share:{lessonNo}`），再叠加 `trip_point` 持久化。
4. **位置点最小暴露**：`trip_point` 仅归属课次的家长与运营可读（FR-117），读取端点 MUST 走
   OwnershipInterceptor 二次校验；撤回授权即停止采集并遵循基线保留期（FR-119）。
5. **订阅消息幂等**：同事件同接收人一条（FR-116）用 `IdempotencyEngine` 或 Redis SETNX（键
   `notify:{eventType}:{receiverAccountNo}:{bizRef}`）保证，下发失败只记日志不回滚业务（FR-115/AC3）。
