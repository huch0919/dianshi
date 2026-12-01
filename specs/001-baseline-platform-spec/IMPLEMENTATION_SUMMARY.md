# 实施摘要（M0 工程基座）

> 批次：M0 ｜ 状态：代码完成，T004/T005/T007/T009/T010 已真库/真 MQ/Compose 验收 ｜ 规格来源：`specs/001-baseline-platform-spec/`

## 1. 本批交付

| 任务 | 内容 | 勾选 |
|---|---|---|
| T001 | OpenAPI 契约校验（`ContractSchemaTest` + `scripts/contract-check.ps1`） | [X] |
| T002 | 错误码、`ApiResult`、全局异常处理与 traceId | [X] |
| T003 | 状态迁移白名单守卫 `TransitionGuard` | [X] |
| T004 | 幂等组件：Redis SETNX + `idempotency_record` 唯一约束 + 请求摘要比对 | [X] 唯一约束与 Redis 均真实验收 |
| T005 | 审计 AOP + `audit_log` 只追加（触发器拦截 UPDATE/DELETE） | [X] 真库验收通过 |
| T006 | Maven 多模块骨架（13 模块）+ ArchUnit 五条边界断言 | [X] |
| T007 | 三数据源装配 + Flyway 基线 + 按库授权脚本 | [X] 真库验收通过 |
| T008 | `Money`（分）、`Bps`（基点）、`Periods`（UTC/自然月） | [X] |
| T009 | 本地消息表 Outbox + RocketMQ 封装（重试/死信/三主题） | [X] 真 MQ 验收通过 |
| T010 | Docker Compose 五容器编排与健康检查 | [X] 五容器 healthy 验收通过 |
| T011 | Vue 3 + TS 骨架、`openapi-typescript`、双角色路由 | [X] |
| T012 | GitHub Actions CI（构建/单测/契约/Flyway/前端） | [ ] 需在 CI 实际跑一次 |

## 2. 验证记录（本地真实执行）

| 命令 | 结果 |
|---|---|
| `mvn -B clean verify`（backend） | BUILD SUCCESS，13 模块全绿；platform-common 34 测试、platform-api 2 测试、bootstrap 1 skipped（CI 门控） |
| `npm run gen:api` | 成功生成 `parent.ts` / `teacher.ts` |
| `npm run build`（vue-tsc + vite） | 成功，`dist` 产出 |
| `npm run dev` + GET `/parent`、`/teacher` | 均 200，返回应用入口 |
| `CI_DB_HOST=127.0.0.1 mvn -pl platform-bootstrap test -Dtest=FlywayBaselineTest,RealDatabaseAcceptanceTest` | BUILD SUCCESS，4 测试全绿（MySQL 8.0.36：ds_domain V1/V2/V3，ds_settlement/ds_pii V0；T004 唯一约束、T005 审计只追加、T007 跨库越权拒绝） |
| `CI_MQ_NAMESRV=127.0.0.1:9876 mvn -pl platform-bootstrap test -Dtest=OutboxRealMqTest` | BUILD SUCCESS，1 测试全绿（RocketMQ 5.3.1：不可用落 PENDING/retry=1，恢复后补发 SENT，真实消费者收到消息） |
| `CI_REDIS_HOST=10.19.33.39 CI_REDIS_DB=1 mvn -pl platform-bootstrap test -Dtest=RedisIdempotencyRealTest` | BUILD SUCCESS，1 测试全绿（真实 Redis：SETNX 首次占用成功、重复占用失败、摘要不被覆盖、结果复用、释放后可重占用） |
| `docker --version` | Docker Desktop 4.101 + WSL 3.0.1（安装目录 `D:\Workbeach\Docker`） |
| `docker compose up -d`（`backend/deploy`） | 5 容器全部 `Up (healthy)`：mysql / redis / elasticsearch / rmqnamesrv / rmqbroker |
| 同一 Compose 栈重跑 4 个验收集成测试 | BUILD SUCCESS，6 测试全绿（Flyway 三库基线、T004 幂等、T005 审计只追加、T007 跨库越权、T009 真 MQ、Redis SETNX） |

## 3. 本批修复

- ArchUnit 测试依赖缺失 → `platform-common/pom.xml` 增加 `archunit-junit5`。
- 空模块导致 `failOnEmptyShould` 失败 → 新增 `archunit.properties` 放行空集合（G8）。
- `IdempotentAspectTest` 通过 CGLIB 代理读字段恒为 null → 改为断言原始目标对象计数。
- `AuditAspect` 拆包导致返回类型不兼容（`ClassCastException`）→ 切面原样返回 `AuditOutcome`，由应用层解包（G5）。
- 契约测试把 operationId 唯一性误用于跨文档 → 按 OpenAPI 规范改为单文档内唯一（G6）。
- 前端 `gen:api` 相对路径多退一级 → 修正为 `../specs/...`。
- `FlywayBaselineTest` 在 IDE 的 `CI=true` 下误触发 → 改为仅 `CI_DB_HOST` 存在时执行（G9）。
- 真库迁移暴露 `audit_log` 的 `before`/`after` 为 MySQL 8 保留字 → SQL 与 `AuditLogWriter` 全部反引号包裹。
- 真库迁移触发 `Error 1419`（binlog 开启且账号无 SUPER）→ 本地 `my.ini`、`docker-compose.yml`、CI service 增加 `--log-bin-trust-function-creators=1`。
- T009 消费者读到主题内历史消息导致断言错位 → 监听器按本次 `aggregateNo` 过滤。

## 4. 待补验（依赖环境）

- T012：CI 实际运行一次，验证契约/Flyway/ArchUnit 门禁。

## 5. 规格缺口

全部记录于 `specs/001-baseline-platform-spec/gaps.md`（G1~G10），未自行修改任何规格制品。
