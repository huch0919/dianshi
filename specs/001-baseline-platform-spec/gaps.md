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
- 仍未覆盖：
  - **Redis 缺失**：T004 的 Redis SETNX 前置去重层仍只有内存替身单测覆盖，未在真实 Redis 上验证；数据库唯一约束层已真库验证。
  - **触发器权限**：MySQL 开启 binlog 时建触发器需 `log-bin-trust-function-creators=1`（或 SUPER）。已在本地 `my.ini`、`docker-compose.yml`、CI service options 三处补齐，真实部署环境需确认该参数。
  - **保留字**：`audit_log` 的 `before`/`after` 是 MySQL 8 保留字，SQL 与 `AuditLogWriter` 已全部反引号包裹，后续迁移新增列需沿用该约定。

## G10 T010 Compose 五容器验收受限于本机无 Docker

- 现象：本机未安装 Docker/Compose（`docker --version` 不可用），无法执行 `docker compose up -d` 后 5 个容器 `healthy` 的验收。
- 当前处理：`deploy/docker-compose.yml` 已完成静态配置（MySQL/Redis/ES/RocketMQ 五服务、健康检查、MySQL `log-bin-trust-function-creators=1`），T010 保持未勾选。
- 待决：在具备 Docker 的环境执行 `docker compose up -d` 并核对 5 个 healthy、`curl localhost:9200` 返回集群信息后再勾选。

