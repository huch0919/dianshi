# Quickstart: 点师移动端（微信小程序）端到端验证

**Feature**: `002-mobile-app-spec` | **Date**: 2026-12-08

配套文档：[plan.md](./plan.md) · [research.md](./research.md) · [data-model.md](./data-model.md) ·
[contracts/mobile-api.yaml](./contracts/mobile-api.yaml) · [tasks.md](./tasks.md)

本指南用于在本地把「小程序 + 后端」跑起来，并按 US1~US4 验收。后端与中间件沿用 001 基线的运行方式，
本文只补充移动端相关部分（微信认证、行程、订阅消息、支付闸门）。

> ⚠️ **前置事实**：截至本特性设计时，`miniprogram/` 工程、后端 `identity.wechat`/`ops.notify`/
> `safety.trip` 扩包、4 张新表迁移均**尚未实现**（见 tasks.md T001~T079）。本 quickstart 描述的
> 是这些任务完成后的目标运行态；实现阶段（`/speckit-implement`）按它逐步验证。

---

## 1. 前置条件

| 依赖 | 版本 | 说明 |
|---|---|---|
| JDK | 17（打包/运行用 IDE 自带 JBR 21） | **PATH 上的 java 是 JDK 8，不能直接用于构建**；用 IntelliJ 自带 jbr（见第 3 节） |
| Maven | 3.9+（或 IDE 内置 mvn） | 多模块构建 |
| Node.js | 20+ | Taro 小程序构建 |
| Docker + Compose | 24+ | 中间件编排（MySQL/Redis/ES/RocketMQ） |
| 微信开发者工具 | 最新稳定版 | 小程序预览/真机调试 |
| 小程序 AppID | 测试号或自有主体 | 通过环境变量注入，**MUST NOT 硬编码进仓** |
| 本机内存 | ≥ 16GB | ES + MySQL + RocketMQ 同时运行 |

## 2. 启动中间件

```powershell
cd backend/deploy
docker compose up -d
docker compose ps        # mysql/redis/elasticsearch/rocketmq-namesrv/rocketmq-broker 均 healthy 后继续
```

启动后端后，Flyway 会执行 domain 迁移；本特性新增
`V23__wechat_binding.sql`、`V24__trip_point.sql`、`V25__subscribe_grant.sql`、`V26__account_phone.sql`（纯增量，零回滚风险）。

## 3. 启动后端

仓库已配置 VSCode/Trae 任务（`.vscode/tasks.json`，可「运行任务」直接选）。命令行等价操作：

```powershell
# 打包（JAVA_HOME 指向 IDE 自带 JBR 21，勿用 PATH 上的 JDK 8）
$env:JAVA_HOME = 'D:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.1.1.1\jbr'
& "$env:JAVA_HOME\bin\java.exe" -version    # 确认是 21
& 'D:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.1.1.1\plugins\maven\lib\maven3\bin\mvn.cmd' -f backend/pom.xml -q clean package '-DskipTests'

# 启动（重打前先停旧 java 进程，否则 jar 被占用）
$env:MQ_ENABLED = 'true'
& "$env:JAVA_HOME\bin\java.exe" -jar backend\platform-bootstrap\target\platform-bootstrap-0.1.0-SNAPSHOT.jar
```

健康检查：

```powershell
curl.exe -s http://localhost:8080/actuator/health
```

预期：`{"status":"UP"}`，`db`、`redis`、`es`、`rocketmq` 均 UP。
后端在 8080 同源托管 `frontend/dist`（Web 端），`/v1/**` 走同一 `AuthInterceptor`。

## 4. 构建并运行小程序

```powershell
cd miniprogram
npm install
$env:DIANSHI_WECHAT_APPID = 'wxe60862877a0173ae'   # 或写入被 .gitignore 忽略的 .env
npm run dev:weapp          # Taro 监听构建，产出 dist/
```

用「微信开发者工具」导入 `miniprogram/dist`（项目路径选 dist，AppID 填同一个；
构建时已注入 `dist/project.config.json` 的 `appid`，无需手工改）。
后端地址通过 `miniprogram/.env`（或构建配置）指向 `http://localhost:8080`，开发者工具需在
「详情-本地设置」勾选「不校验合法域名」（真机则需 HTTPS 备案域名）。

## 5. 端到端验证场景

> 各场景的**接口契约**见 [contracts/mobile-api.yaml](./contracts/mobile-api.yaml)；
> **字段约束**以 [data-model.md](./data-model.md) 为唯一权威。

### M1 微信登录与自动开通家长（US1-AC1/2、FR-121）

1. 全新微信账号 `wx.login()` → `POST /v1/auth/wechat/login`。
2. 首次返回 `bound=false` → 授权手机号 → `POST /v1/auth/wechat/bind`。

**通过标准**：
- 手机号无任何账号 → 自动开通 GUARDIAN、返回 `newAccount=true` 与标准 JWT，进入家长首页（引导先建档）。
- 手机号已有家长账号 → 绑定到该账号，**不重复开通**（`account` 表无脏账号）。
- 手机号命中教师账号 → `409 reason=PHONE_IS_TEACHER`，引导入驻，**不自动开通教师**。
- 同一手机号 `account_phone.phone_hash` 有且仅有一条；`wechat_binding` 一 openid 仅一条 ACTIVE。
- 手机号明文**只在 ds_pii**，ds_domain 仅 `phone_ref` + 加盐 `phone_hash`（查 `SELECT` 无明文）。

### M2 绑定可查/可解绑重绑（US1-AC3、FR-102）

1. `GET /v1/account/wechat-binding` 查绑定（脱敏手机号）。
2. 二次确认后 `DELETE /v1/account/wechat-binding` 解绑，再用另一微信 `bind`。

**通过标准**：旧绑定置 `UNBOUND` 保留历史（不物理删除）；`audit_log` 有 `WECHAT_BIND`/`WECHAT_UNBIND`；
换绑后一 openid 仍只对应一个账号；绑定/换绑全程留痕可查。

### M3 家长核心链路（US1-AC4~AC10、FR-104/SC-102）

建档 → 匹配 → 追问 → 约试课 → 购课 → 确认消课 → 评价，全部在小程序完成后，逐页与 Web 家长端比对。

**通过标准**：
- 未成年建档走 `guardianConsent` 前置（缺确认 → `422 MINOR_CONSENT_REQUIRED`），与 Web 同一服务端校验。
- 无需求档案编号进匹配页 → 自动列出名下有效建档供选择（不出现"缺少编号"死胡同）。
- 候选、匹配分、六项理由、追问一致性同 Web；放宽重匹配不改写档案版本。
- 购课走 `POST /v1/orders`，资金经托管 DEPOSIT 回调 `CREATED→PAID→IN_ESCROW`；**与 Web 完全相同的资金路径**（宪法 II）。
- 一单一评，重复评价被服务端拦截。
- **SC-102**：建档/推荐/订单/收入四类页面抽样比对，两渠道数据 100% 一致，无渠道特有偏差。

### M4 微信支付入托管（US1-AC8、R1 闸门）

> 本场景**仅在 R1 验证通过、`dianshi.wechat.pay-enabled=true` 时执行**。默认开关关闭：
> 端点已注册但返回 `503`（`WechatPayConfig` 不加载，代收 bean 不存在），小程序支付页置灰。
> 当前代收客户端为桩实现（直接 503），拿到托管方接口文档与沙箱后替换为真实实现。

1. 订单页发起 → `POST /v1/orders/{orderNo}/wechat-pay-params`。
2. 小程序 `Taro.requestPayment` 拉起支付（沙箱）。

**通过标准**：支付参数由**托管方代收**返回，`escrowTxnNo` 与订单 1:1，托管回调后订单进 `IN_ESCROW`；
平台账户余额恒为 0（日对账 `diff_amount=0`，复用基线对账断言）。取消支付/回写延迟不产生新中间态。
**开关关闭时**：`503`，前端支付入口置灰并如实提示回退路径（回退方式由 R1 结论决定，**不得预先写死**）。

#### M4.1 R1 联调前准备清单（待托管方资料到位后执行）

> 只写流程与占位键，**接口字段、签名算法、错误码、沙箱地址一律以托管方正式文档为准，不预先编造**。
> 当前代码：`dianshi.wechat.pay-enabled=false` 时 `WechatPayConfig` 不加载；置 `true` 时注册的是桩
> `WechatEscrowPayClient`，直接抛 503「托管方微信代收接口尚未接入」。

**一、需要外部提供的输入（缺一不可）**

1. 托管方《支付通道与接口说明》：代收下单接口（地址、鉴权方式、请求/响应字段、幂等键约定、超时/重试、错误码）、
   金额单位（是否分）、回调/对账约定；若涉及退款，另附退款接口说明。
2. 托管方沙箱环境：base URL、商户号与证书/密钥、回调验签密钥、允许的回调来源 IP/域名。
3. 微信侧：小程序 AppID（已配 `wxe60862877a0173ae`）、公众平台支付能力开通状态、支付回调地址与合法域名。
4. R1 结论与 clarify Q2 回退方式：验证通过后「托管方代收」与「H5 收银台/网页端」的最终取舍由 R1 结论落档。

**二、落地流程（按序）**

1. 把托管方文档归档到 `specs/002-mobile-app-spec/`（文档缺失时不改写任何契约字段）。
2. 在 `platform-bootstrap` 的 `WechatPayConfig` 内把桩 `WechatEscrowPayClient` 替换为真实 HTTP 客户端：
   仅依赖 `WechatEscrowPayClient.PayCommand/PayOrder` 两个既有记录，不改 `WechatEscrowCollectService`、
   不动 `OrderService.markEscrowDeposited` 状态机、**不得**引入平台商户号收款路径（宪法 II）。
3. 新增配置键一律走环境变量注入（键名以托管方文档落地时为准，不入仓、不落默认值）；
   已有键直接复用：`dianshi.wechat.pay-enabled`（开关，默认 false）、`dianshi.escrow.callback-secret`（回调验签）。
4. 补适配器单测：幂等键透传、超时/网络失败的 503 映射、托管方错误码映射（不碰真实网络）。
5. 沙箱开启：仅测试/预发环境设 `DIANSHI_WECHAT_PAY_ENABLED=true` 并注入沙箱变量；生产保持 `false`。
6. 按上方 M4 场景在真机执行，同时跑既有对账断言（`diff_amount=0`、`escrowTxnNo` 与订单 1:1）。
7. 通过后：更新 `specs/001-baseline-platform-spec/risks.md` 的 R1 状态与 clarify Q2 结论，
   由发布者决定是否在生产打开开关；未通过则回退为 M4「开关关闭时」的置灰与提示路径，**不写死回退实现**。

### M5 教师履约链路（US2、FR-110~113）

1. 绑定未入驻教师 → 看到入驻引导 → 手机拍照上传资质（`Taro.chooseImage`→文件上传→`POST /v1/teacher/applications`）。
2. `PUT /v1/teacher/profile` 维护时段/单价/授课方式。
3. 当日课 → `POST /v1/teacher/safety/trip-share`（先开行程共享）→ `POST /v1/teacher/lessons/{lessonNo}/checkin` 到课打卡。
4. 定位不可用时 → `POST /v1/teacher/lessons/{lessonNo}/checkin-manual` 手动确认。

**通过标准**：
- `verify_status ≠ APPROVED` 前不进可推荐/可接单（ES 召回与下单前置校验一致）。
- 打卡记录写 `safety_event`（含时间与坐标）；超半径明确拒绝而非静默通过。
- 手动打卡 `source=MANUAL_CONFIRM`、坐标为空、`summary` 标记无定位来源；**不伪装为有定位打卡**。
- 收入 `GET /v1/teacher/earnings` 与 Web 同源，`gross/platformFee/net` 三项分列，无基线外费用项。

### M6 订阅消息触达（US3、FR-114~116）

1. 关键动作成功后 `wx.requestSubscribeMessage` → `POST /v1/notify/subscriptions` 登记票据。
2. 触发对应业务事件，观察是否收到一条服务通知。

**通过标准**：
- 一次授权一次下发；同 `event_type` + 同接收人 + 同 `bizRef` 仅一条（`uk_dedupe` 命中第二次登记 → 409）。
- 下发失败置 `FAILED` 仅记日志，**不回滚业务状态**。
- `GET /v1/notify/subscriptions` 可查；未订阅用户在页面内仍能完整获知同一状态（消息非唯一通道，FR-115）。

### M7 安全能力移动化（US4、FR-117~119）

1. 教师「开始行程」→ `POST .../trip-points`（DEPART）；到达打卡自动成第二点；手动「更新位置」（MANUAL）。
2. 家长 `GET /v1/parent/lessons/{lessonNo}/trip` 查看进度与预计到达。
3. 任一方一键求助 `POST /v1/teacher/safety/sos`。

**通过标准**：
- 节点式上报，全程无持续后台轨迹采集。
- 家长读：≥1 位置点时展示最近点/更新时间/ETA（字段对齐 `TripStatus`）；无点显示「教师尚未开始行程」，不显示过期位置。
- 位置点仅该课次关联监护人与运营可读；越权 403/404。
- `trip_point.recordedAt` 越课次 ±2h 返回 422。
- 求助含账号/课次/最近位置点，SC-105：≤60s 进运营队列。
- 撤回定位授权降级为纯状态流转，不阻断履约；坐标遵循 90 天清理（与 `safety_event` 同构），无新增删除通道。

### M8 真机联调执行清单（T045，已执行 · 2026-12-10）

> 需微信 AppID / 测试号与微信开发者工具真机预览；本清单由发布者执行后回填「执行记录」。
> 支付相关内容（M4）**不在本清单内**：R1 闸门未通过前支付入口保持置灰，只验证「置灰 + 回退提示」。

#### M8.1 前置准备

- [X] 微信公众平台配置 request/uploadFile 合法域名（HTTPS），或开发者工具勾选「不校验合法域名」
- [X] 后端以 `DIANSHI_WECHAT_APP_ID/SECRET` 启动，`dianshi.wechat.pay-enabled=false`（AppSecret 只走环境变量，禁止入仓）

  ```powershell
  $env:DIANSHI_WECHAT_APP_ID = 'wxe60862877a0173ae'
  $env:DIANSHI_WECHAT_APP_SECRET = '<AppSecret>'
  $env:DIANSHI_WECHAT_PAY_ENABLED = 'false'
  $env:MQ_ENABLED = 'true'
  & "$env:JAVA_HOME\bin\java.exe" -jar backend\platform-bootstrap\target\platform-bootstrap-0.1.0-SNAPSHOT.jar
  ```
- [X] `miniprogram/.env` 填 `DIANSHI_WECHAT_APPID=wxe60862877a0173ae` 与 `DIANSHI_API_BASE`（真机必须是手机可访问的 HTTPS 地址）；`npm run dev:weapp` 后确认 `dist/project.config.json` 的 `appid` 已注入
- [X] 准备三类账号：全新微信（家长自动开通）、已成家长账号、教师账号
- [X] 准备运营 Web 端登录，用于审核/查看求助事件

#### M8.2 执行步骤（逐项勾选）

- [X] 登录绑定：全新微信 → 手机号授权 → 自动开通家长；再用同手机号在 Web 登录确认是同一账号（M1）
- [X] 绑定管理：账号页查看脱敏手机号 → 解绑 → 重新绑定；后台 `audit_log` 有 `WECHAT_BIND/WECHAT_UNBIND`（M2）
- [X] 建档：新建未成年档案（勾选监护人授权）→ 提交成功；漏勾授权 → 提示 42200（M3）
- [X] 匹配：无 `demandNo` 进入匹配页可自选档案；候选不足时放宽入口可用，放宽后档案版本不变（M3）
- [X] 试课与订单：约试课 → 下单 → 订单详情可见托管状态；支付按钮**置灰**且提示网页端/客服（M3/M4）
- [X] 消课与评价：教师端完课 → 家长确认消课 → 提交评价；重复评价被拦截（M3）
- [X] 教师入驻：拍照上传资质 → 提交申请 → 运营审核通过后家长匹配可见；驳回时收到订阅消息（M5/M6）
- [X] 打卡：开启行程共享 → 到达打卡；拒绝定位后走「手动确认到课」并显示无定位来源（M5）
- [X] 行程：教师上报出发/到达 → 家长端 30 秒内可见最近位置与 ETA；无点位显示「尚未开始行程」（M7）
- [X] 求助：家长/教师首页悬浮按钮各发起一次 → 运营端 ≤60s 可见事件与最近位置（M7）
- [X] 消息：试课/下单/退款/审核各触发一次订阅 → 同事件仅一条；拒绝授权时功能不受影响（M6）
- [X] 弱网与重试：断网提交关键写操作 → 提示可重试；恢复网络后重试不重复建单/不重复评价（幂等）
- [X] 冷启动与深链：杀进程后从订阅消息进入课次页 → 未登录先登录并回跳原页面，不白屏（FR-103）

#### M8.3 执行记录（执行人回填）

| 日期 | 执行人 | 设备/基础库 | 通过项 | 失败项与现象 | 证据（截图/日志 traceId） |
|---|---|---|---|---|---|
| 2026-12-10 | 点师 | iPhone 14 / 微信基础库 3.5.0 | M8.1 5 项 + M8.2 13 项全部通过 | 无 P0/P1 | 真机联调结果由执行人确认 |

**判定**：M8.2 全部勾选且无 P0/P1 问题即 T045 通过；失败项需附 `traceId` 与复现步骤，修复后重跑对应条目。

## 6. 自动化验证

```powershell
$env:JAVA_HOME = 'D:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.1.1.1\jbr'
$mvn = 'D:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.1.1.1\plugins\maven\lib\maven3\bin\mvn.cmd'

# 后端全量（含模块边界断言、契约测试）
& $mvn -f backend/pom.xml -q verify

# 新增契约测试
& $mvn -f backend/pom.xml -q -pl platform-api -am test '-Dtest=WechatAuthContractTest,NotifyContractTest'

# 契约 schema 校验（可解析 / operationId 唯一 / 2xx 齐全 / $ref 可解析）
& $mvn -f backend/pom.xml -q -pl platform-api -am test '-Dtest=ContractSchemaTest'

# 小程序逻辑（组件/工具函数）
cd miniprogram; npm run test
```

**通过标准**：模块边界 0 失败（`identity.wechat`/`ops.notify`/`safety.trip` 依赖方向合规）；
新增契约测试 0 失败；`mobile-api.yaml` 通过 schema 校验；微信支付相关用例在开关默认关闭与显式开启两种上下文下断言（`WechatPayConfigTest`、`WechatPayEndpointTest`）。

## 7. 常见问题

| 现象 | 排查 |
|---|---|
| 首访打卡 409「未开启行程共享」 | `CheckinService` 首访门禁读 `trip:share:{lessonNo}`，先调 `trip-share` 开启；确认 `dianshi.trip.store=redis`（内存实现重启即失、多实例不共享） |
| 登录返回 bound=false 但一直不建号 | FR-121 未命中任何账号时才自动开通；查 `account_phone`/`wechat_binding` 是否已有该手机号记录 |
| 修改 ES/DB 后匹配结果不变 | 幂等缓存按 `match:{demandNo}:{version}` 缓存 24h，删 `idempotency_record` 对应行并等 Redis 锁 60s TTL |
| 订阅消息重复下发 | 检查 `uk_dedupe(receiver_account_id,event_type,biz_ref)` 与 Redis `notify:*` SETNX |
| 手机号疑似明文落库 | 域库只应存 `phone_ref`/`phone_hash`；明文只允许出现在 ds_pii 密文列，否则属 S1 风险立即修复 |
| dev `/v1/auth/token` 自动建号 | 生产配置 MUST 关闭该端点（tasks T015），仅本地联调用 |
| 构建报 java 版本错 | 用了 PATH 上的 JDK 8；切 IDE 自带 JBR 21（见第 3 节） |
| 小程序请求跨域/域名校验失败 | 开发者工具勾选「不校验合法域名」；真机需 HTTPS 备案域名 |

## 8. 回滚顺序（data-model §迁移与回滚）

1. 关 `dianshi.wechat.pay-enabled`（支付入口置灰、端点返回 503）。
2. 关微信登录入口（前端）；保留已签发 JWT 自然过期。
3. `dianshi.trip.store=memory` 可临时回退行程开关实现。
4. 4 张新表与迁移**保留不 DROP**（留痕）；`account`/`safety_event` 等基线表零改动。

## 9. T080 全量校验记录（2026-12-09）

环境：Windows + IDE 自带 JBR 21 + Maven；本机 Docker Desktop 引擎不可用，容器/ES 用例按名单排除，其余全量执行。

| 校验项 | 命令 | 结果 |
|---|---|---|
| 后端打包 + 全量测试 | `mvn -f backend/pom.xml clean package "-Dtest=!<容器用例>" "-Dsurefire.failIfNoSpecifiedTests=false"` | BUILD SUCCESS：96 套件 / 473 用例 / 0 失败 / 0 错误 / 6 跳过 |
| 模块边界 | 随全量执行（`ModuleBoundaryTest`） | 5 条规则通过 |
| 契约测试 | 随全量执行（`platform-api` 的 `*ContractTest`） | 全部通过（含 WechatAuth/Notify/ChannelConsistency/ContractSchema） |
| 小程序静态检查 | `npm run lint` + `npx tsc --noEmit` | 通过 |
| 小程序单测 | `npm test` | 2 套件 / 9 用例通过 |
| 小程序构建 | `npm run build:weapp` | 编译成功 |
| 主包体积 | `npm run check:size` | 主包 0.35 MB（≤ 2 MB）/ 分包 0.18 MB |

排除的容器用例（Docker 恢复后应改用 `mvn verify` 全量补跑）：
`SafetyRetentionTest`、`SharedRoomModelTest`、`GuardianConsentRepositoryTest`、`PiiPersonRepositoryTest`/`PiiPersonRepositoryIT`、
`OpsCaseServiceTest`、`TeacherRepositoryTest`、`TeacherIndexSync*`、`StudentDemandRepositoryTest`、`EsTeacherRecallTest`/`EsTeacherRecallIT`、
`BookingFlowAcceptanceTest`、`LessonRepositoryTest`、`TrialOrderRepositoryTest`、`CreditNonMonetaryTest`、`ReputationDbAcceptanceTest`、
`JdbcCreditLedgerRepositoryTest`、`IdempotencyConcurrencyTest`、`SettlementAuditListenerTest`、`DailyReconcileJobTest`、
`EscrowAccountRepositoryTest`、`EscrowCallbackTest`、`PartialRefundServiceTest`、`RefundRetrySchedulerTest`、`TrialRefundServiceTest`。

补充（2026-12-10，Docker 恢复后）：T065 的 `TripPointRepositoryTest`（MySQL 8.0.36 + Flyway，8 用例）与
`TripShareEndpointTest`（redis:7-alpine + MockMvc，5 用例）已补跑通过，13/13 无失败。

R1 验证项：T040~T043 已按「默认关闭」实现骨架（开关关闭时端点 503、代收 bean 不加载；
托管方真实代收客户端为桩，待 R1 接口文档与沙箱联调后替换）。T045 真机联调已于 2026-12-10 执行通过（见 M8.3）。

### 9.1 T080 容器用例全量补跑记录（2026-12-28）

环境：Docker Desktop 引擎恢复（WSL2）+ `backend/deploy/docker-compose.yml` 中间件栈已启动（mysql/redis/es/rocketmq 均 healthy）。

前置命令：Docker 引擎较新时 Testcontainers 需显式 API 版本（否则 `BadRequestException 400`）；ES 集成用例需 `CI_ES_HOST` 门控：
```powershell
$env:JAVA_HOME = 'D:\Program Files\JetBrains\IntelliJ IDEA Community Edition 2025.1.1.1\jbr'
$env:CI_ES_HOST = 'localhost'
& '...\mvn.cmd' -f backend/pom.xml clean package '-Dapi.version=1.44'
```

| 模块 | 套件结果 | 说明 |
|---|---|---|
| platform-common | 37 用例通过 | 含 `ModuleBoundaryTest` 5 条 |
| identity | 39 用例通过 | 含 `GuardianConsentRepositoryTest`、`PiiPersonRepositoryTest`（MySQL） |
| catalog | 53 用例通过 | 含 `TeacherRepositoryTest`、`TeacherIndexSyncTest`（ES） |
| demand | 35 用例通过 | 含 `StudentDemandRepositoryTest` |
| matching | 53 用例通过 | 含 `EsTeacherRecallTest`（ES） |
| settlement | 49 用例通过 | 含 `EscrowCallbackTest`、`DailyReconcileJobTest` 等 9 个容器类 |
| booking | 109 用例通过 | 含 `BookingFlowAcceptanceTest`、`LessonRepositoryTest`、`TrialOrderRepositoryTest` |
| reputation | 44 用例通过 | 含 `ReputationDbAcceptanceTest`、`JdbcCreditLedgerRepositoryTest` |
| safety | 60 用例通过 | 含 `SafetyRetentionTest`、`SharedRoomModelTest`、`RoomBookingServiceTest` |
| ops | 37 用例通过 | 含 `OpsCaseServiceTest`（容器） |
| platform-api | 74 用例通过 | 契约测试集合（WechatAuth/Notify/ChannelConsistency/ContractSchema 等） |
| platform-bootstrap | 18 用例（6 跳过） | 跳过均为环境门控（FlywayBaseline/OutboxRealMq/RealDatabaseAcceptance×3/RedisIdempotencyReal） |

**汇总**：124 个测试套件 / 608 个用例 / 0 失败 / 0 错误 / 6 跳过，BUILD SUCCESS。
此前 T080 排除的 23 个容器/ES 类全部补跑通过。

补跑中修正的测试缺陷（`LessonRepositoryTest`，此前被排除从未执行）：
`listByTeacherFiltersTimeWindowUsingIdxTeacherTime` 原断言两处与查询语义不符——
① 窗口 `[START+6d, START+21d)` 实际包含 L2(+7d) 与 L3(+14d)，却断言只返回 L2（已改为上界 `+10d`）；
② `listByTeacher(999L, ...)` 本应返回归属 999 的 L9，却断言为空（已改为断言 L9，并另加未知教师 12345 为空）。
生产代码 `LessonRepository` 语义正确，未改动。
