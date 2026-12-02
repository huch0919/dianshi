# M0 实现缺口与待决事项

> 记录实现过程中发现的规格/契约缺口。按纪律，缺口不做自行发明，等待上游确认。

## G1 契约未声明 `additionalProperties: false`

- 现象：四份 `contracts/*.yaml` 的 schema 均未关闭额外字段；schema 级「未声明字段拒绝」无法仅凭契约验证。
- 当前处理：`ContractSchemaTest` 校验 schema 引用完整性与 operation 结构；未知字段拒绝由运行时 Jackson 默认 `FAIL_ON_UNKNOWN_PROPERTIES=true` 兜底，并在测试中验证该默认值。
- 待决：是否在契约 schema 统一补 `additionalProperties: false`（属于契约变更，需上游确认）。

## G2 前端角色路由无真实鉴权

- 现象：M0 前端仅按 `meta.role` 与 localStorage 标记渲染家长端/教师端骨架，未接入登录态与 token。
- 原因：鉴权由 identity 模块在 M1 落地，spec 未定义前端 token 存储与刷新契约。
- 待决：M1 实现登录契约后补路由守卫与 401 处理。

## G3 settlement / pii 库 M0 无表结构

- 现象：`data-model.md` 中 settlement、pii 表分别在 M3/M4、M1 落地；M0 仅有空迁移 `V0__baseline.sql` 建立 `flyway_schema_history` 基线。
- 影响：T007 验收的「三库各有基线记录」可满足；「用 ds_domain 查 settlement_ledger 报权限错误」需在 M3 建表后复验。

## G4 Compose 的 broker 广播地址仅适用本机

- 现象：`deploy/rocketmq/broker.conf` 固定 `brokerIP1=127.0.0.1`，容器外客户端可连，但跨主机/CI 场景需覆盖。
- 待决：部署阶段改为环境变量注入 `brokerIP1`。

## G5 审计切面不拆包 AuditOutcome

- 现象：`AuditAspect` 最初尝试把 `AuditOutcome.data()` 直接返回给调用方，但 Spring AOP 要求 advice 返回值与目标方法声明返回类型兼容，声明为 `AuditOutcome<T>` 的方法返回 `T` 会抛 `ClassCastException`。
- 当前处理：切面只记录审计日志并原样返回 `AuditOutcome`，由应用层调用 `.data()` 解包。已在切面 Javadoc 与单测中固化该语义。
- 待决：若设计希望切面统一拆包，需要将审计方法签名改为 `Object`/接口化，属设计变更，需上游确认。

## G6 operationId 跨契约文档重名

- 现象：`parent-api.yaml` 与 `teacher-api.yaml` 均声明 `operationId: reviewLesson`（家长评价、教师评价两个不同操作）。
- 当前处理：按 OpenAPI 规范将唯一性约束限定为「同一文档内唯一」，`ContractSchemaTest` 按文档分别校验。
- 待决：若后续要做全局 operationId 单一索引（如统一 SDK 生成），需上游裁决是否重命名教师侧 operationId。

## G7 数据源隔离的 ArchUnit 断言为代理规则

- 现象：业务模块通过 `@Qualifier("settlementDataSource")` 字符串注入数据源，ArchUnit 只能分析类型依赖，无法识别字符串注入。
- 当前处理：规则改为「业务模块不得依赖 `com.dianshi.bootstrap..`」（三数据源唯一装配点），作为可断言边界。
- 待决：更严格的做法是在 bootstrap 之外禁止暴露 settlement 数据源 Bean，或引入自定义静态检查，需架构确认。

## G8 M0 阶段 ArchUnit 空集合放行

- 现象：`matching`、`settlement`、`ops` 等模块在 M0 尚无实现类，依赖方向规则命中空集合会直接失败。
- 当前处理：`platform-common/src/test/resources/archunit.properties` 设置 `archRule.failOnEmptyShould=false`，模块落地后规则自动生效。
- 待决：M1 起模块产生实现类后，建议移除该放行并逐条确认。

## G9 依赖真库/真 MQ 的验收项需要在有中间件的环境验证

- 现象：初始离线环境无 MySQL、Docker、RocketMQ。
- 当前处理（已补验）：本地以便携版 MySQL 8.0.36 + RocketMQ 5.3.1 搭建三库与 NameServer/Broker 后，以下真库/真 MQ 验收已通过：
  - `FlywayBaselineTest`（`CI_DB_HOST=127.0.0.1`）：`ds_domain` 应用 V1/V2/V3，`ds_settlement`、`ds_pii` 各应用 V0，三库基线记录齐备。
  - `RealDatabaseAcceptanceTest`（3 条全绿）：T004 幂等唯一约束、T005 审计只追加（UPDATE/DELETE 均被拒）、T007 跨库查询越权拒绝。
  - `OutboxRealMqTest`（`CI_MQ_NAMESRV=127.0.0.1:9876`）：MQ 不可用时落 `PENDING` 且 `retry_count=1`；恢复后补发 `SENT`，真实消费者收到消息。
  - `RedisIdempotencyRealTest`（`CI_REDIS_HOST=10.19.33.39`、DB 1）：首次 SETNX 占用成功、同/异摘要重复占用均失败且不覆盖首次摘要、结果可复用、释放后可重新占用。
- 仍未覆盖：
  - **触发器权限**：MySQL 开启 binlog 时建触发器需 `log-bin-trust-function-creators=1`（或 SUPER）。已在本地 `my.ini`、`docker-compose.yml`、CI service options 三处补齐，真实部署环境需确认该参数。
  - **保留字**：`audit_log` 的 `before`/`after` 是 MySQL 8 保留字，SQL 与 `AuditLogWriter` 已全部反引号包裹，后续迁移新增列需沿用该约定。

## G10 T010 Compose 五容器验收（已补验）

- 现象：初始环境未安装 Docker/Compose，无法执行 `docker compose up -d` 后 5 个容器 `healthy` 的验收。
- 当前处理（已补验）：启用 WSL 功能并安装 WSL 3.0.1 + Docker Desktop 4.101（安装目录 `D:\Workbeach\Docker`）后，在 `backend/deploy` 执行 `docker compose up -d`：
  - `dianshi-mysql`、`dianshi-redis`、`dianshi-elasticsearch`、`dianshi-rmqnamesrv`、`dianshi-rmqbroker` 五容器全部 `Up (healthy)`。
  - `SHOW DATABASES` 确认 `ds_domain`、`ds_settlement`、`ds_pii` 已由初始化脚本创建。
- 同时在同一 Compose 栈上重跑 `FlywayBaselineTest`、`RealDatabaseAcceptanceTest`、`RedisIdempotencyRealTest`、`OutboxRealMqTest`，6 条测试全绿。
- 环境备注：Docker Hub 直连不可达，通过 `~/.docker/daemon.json` 配置 `docker.m.daocloud.io` 等镜像源拉取镜像；Docker 数据盘仍位于 `%LOCALAPPDATA%\Docker\wsl`（C 盘），如需迁移需在 Docker Desktop 设置中改 Disk image location。

---

## M1 追加缺口

## G11 M1 登录为 dev 免密模式

- 现象：`POST /v1/auth/token`（AuthController）按 username 自动建号并签发 24h JWT，不校验密码（account 表已有 password_hash 列，值为空）。
- 影响：仅可用于本地/演示环境；生产化前必须替换为 BCrypt 密码校验 + 登录限流。
- 待决：登录契约（用户名/密码/验证码/刷新 token）未在 contracts 中定义，需上游确认后补契约与实现。

## G12 catalog 对当前账号的获取经由 AuditContext

- 现象：catalog 的 pom 未声明 identity 依赖（模块边界），教师端 Controller 无法编译期引用 `AuthPrincipal`，当前账号改从 `AuditContext.actorAccountId()` 获取（AuthInterceptor preHandle 已把 principal 写入，语义等价）。
- 待决：若希望强类型化，可由 platform-api 注入 `PrincipalResolver` SPI 或 identity 提供轻量 `AuthContext` 共享类型，属架构决策，需上游确认。

## G13 data-model 缺失三张 M1 已建表

- 现象：`account`（identity，V5）、`application_record`（catalog，V4）、`credential`（catalog，V6）三张表在 `data-model.md` 中无定义，M1 按最小必要字段落库。
- 影响：T077 已有「补齐共享教室数据模型并回写 data-model」的先例；三张表需同样回写。
- 待决：回写 data-model.md 第 12 节「支撑表」或新增章节（字段以迁移文件为准），属规格文档同步，待上游确认后执行。

## G2 进度更新（前端登录态）

- M1 已接入：`shared/api/http.ts` 自动携带 `Authorization: Bearer`（localStorage `dianshi.token`），教师端页面经 `ensureTeacherToken` 自动换取 dev token；mock 模式（`VITE_USE_MOCK=1`）供无后端演示。
- M2 已接入：家长端 `ensureGuardianToken`，`ApiError.details` 解析错误体平铺字段（409 relaxable 建议直达前端）。
- 仍缺：路由守卫对 401 的统一处理与 token 过期刷新，待登录契约（G11）确定后补齐。

---

## M2 追加缺口

## G14 教师学科/学段/地理资料缺产品化入口

- 现象：teacher 的 `subject_codes`、`grade_band`、`base_location` 在入驻/档案编辑（T022）中均无写入路径；`ProfileUpdateService` 仅覆盖 styleTags/availability/price/online/radius/坐标（坐标经 updateProfile 可写但页面未提供）。M1/M2 E2E 通过 SQL 直改教师资料后再审核通过来灌入测试教师。
- 影响：真实用户无法自助补全学科与学段；匹配召回依赖这些字段。
- 待决：入驻申请的 certificates 已含学科信息（ApplicationSubmitCommand.certificates 未含 subjectCodes/gradeBand）——需上游确认是「申请单带学科/学段审核通过时回填 teacher」还是「档案编辑开放 subjectCodes/gradeBand」，属契约变更，需确认后实施。

## G15 匹配召回的时段过滤落在打分层

- 现象：teacher_index 文档未含 availability（可授课时段），T033 的 ES 召回仅做学科/学段/模式/预算/地理过滤，时段交集在打分层 TIME 特征体现（不排除零交集教师）。
- 影响：纯时段完全不匹配的教师仍占召回名额（分数低靠后），候选极多时需上翻页。
- 待决：是否将 availability 同步进 ES 并在召回层过滤，属索引结构变更，需上游确认。

## G13 进度说明

- `account`（V5）、`application_record`（V4）、`credential`（V6）、`student_profile`/`demand_profile`（V7）、`match_result`（V8）已按 data-model 落地；`demand_profile.demand_no` 未设行级唯一（版本链多行共享，由 uk_student_version 承载），迁移内有注释说明，回写 data-model 时需一并注明。

---

## M3 追加缺口

## G16 trial_lesson 爽约字段为 data-model 补充列

- 现象：T109（试课爽约比例）验收要求写入 `no_show_party/no_show_at/refund_ratio_bps`，但 data-model §5 trial_lesson 未定义这些字段（§7 lesson 有，但 lesson 表属 M4 且与试课表分离）。
- 当前处理：V9 迁移在 trial_lesson 追加三列 + `CHECK (refund_ratio_bps IN (0,5000,10000) OR NULL)`；正课爽约在 M4 按 §7 lesson 字段实现。
- 待决：回写 data-model §5（补充列）或裁定试课爽约统一挂 lesson 表，需上游确认。

## G17 escrow_account.expected_total_cents 为建账补充列

- 现象：T099 要求「amountCents 与订单不一致时 FAILED 不入账」，但 settlement 禁止读取 ds_domain.order，data-model §12 escrow_account 无期望金额列。
- 当前处理：booking 经 SettlementPort.openEscrowAccount(orderNo, expectedTotalCents) 建账时写入期望总额，settlement 仅凭本库数据完成金额校验。
- 待决：回写 data-model §12 或改由回调体携带订单金额快照，需上游确认。

## G18 refund_record 允许 trial_no（试课退款）

- 现象：试课退款（T049）无订单号，data-model §12 refund_record.order_no 隐含 NOT NULL。
- 当前处理：V1 迁移放宽 order_no 为 NULL 并新增 trial_no 列 + `CHECK (order_no IS NOT NULL OR trial_no IS NOT NULL)`。
- 待决：回写 data-model §12，需上游确认。

## G19 trial_review 表由 M3 补充

- 现象：三方试课评价（T050）在 data-model 中无对应表（§9 review 仅覆盖订单课次评价）。
- 当前处理：V9 建 trial_review（uk_trial_reviewer 一角色一评，scores JSON 兼容家长端四维与教师端三维评分结构）。
- 待决：回写 data-model 或裁定试课评价并入 review 表（需加 trial_no 维度），需上游确认。

