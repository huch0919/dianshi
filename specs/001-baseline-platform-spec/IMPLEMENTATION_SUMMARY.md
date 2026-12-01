# 实施摘要（M0 工程基座 + M1 身份与供给）

> 批次：M0 + M1 ｜ 状态：M0 除 T012（CI 实际运行）外全部验收；M1 全部任务（T013~T025）完成并通过真栈端到端验收 ｜ 规格来源：`specs/001-baseline-platform-spec/`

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
| T012 | GitHub Actions CI（构建/单测/契约/Flyway/前端） | [ ] 文件已建，待 GitHub 可达后实际运行 |
| T013 | 教师入驻契约测试（锁定字段与 409 语义，反向模拟验证） | [X] |
| T014 | `verify_status` 状态机 + 到期扫描（60s 周期调度） | [X] |
| T015 | 入驻提交幂等（键 `application:{accountId}:submit`） | [X] |
| T016 | 审核通过/驳回审计（`TEACHER_VERIFY_APPROVE/REJECT`） | [X] |
| T017 | 账户/JWT 鉴权（GUARDIAN/TEACHER/OPS）+ 归属拦截器 | [X] 他人订单 403 完整链路待 M3 回归 |
| T018 | PII 独立库 + AES-256-GCM 字段级加密（密钥版本化） | [X] 真库密文验收 |
| T019 | `teacher`/`application_record` 表与仓储（Testcontainers） | [X] |
| T020 | 资质材料上传（channel/verifiedAt/expireAt 三字段） | [X] |
| T021 | 运营审核流接口（清单/通过/驳回）+ 教师端申请查询 | [X] |
| T022 | 档案编辑（非 APPROVED 改价 409；订单快照 M3 回归） | [X] |
| T023 | 教师索引 ES 同步（APPROVED 入索引，EXPIRED 摘除） | [X] 真实 ES 验收 |
| T024 | 教师端入驻与档案页面（审核状态/驳回原因/重新提交） | [X] |
| T025 | quickstart V2 端到端验证 | [X] 14/14 通过 |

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
| `mvn clean verify`（M1 全量，13 模块） | BUILD SUCCESS；catalog 50 测试（含 Testcontainers MySQL 8.0.36 V1–V6 迁移、ES 集成 3 条）、identity 19 测试（JWT/拦截器/PII 加解密）、platform-api 7 测试（契约） |
| 真实栈启动 `platform-bootstrap-0.1.0-SNAPSHOT.jar` | Tomcat 8080 UP；Flyway 对真实库应用 `ds_domain` V4(teacher+application_record)/V5(account)/V6(credential)、`ds_pii` V1(pii_person 等三表) |
| `e2e-v2-teacher-onboarding.ps1`（quickstart V2） | 14/14 通过：幂等重放同单、PENDING 不入 ES 索引、改价 409、审核通过后 ES 可检索、驳回原因可见且重提回 PENDING、60s 到期扫描摘除 EXPIRED 教师、`audit_log` 留痕原因非空 |

## 3. 本批修复（M0）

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

## 4. 本批修复（M1）

- T015 服务层完成但漏掉对外 `POST /v1/teacher/applications` 端点（契约 201）→ E2E 首轮暴露，已补 `TeacherApplicationController.submitApplication`。
- E2E 脚本三类 Windows 编码陷阱：PS5 无 BOM 按 GBK 读脚本（补 UTF-8 BOM）、字符串 body 按 GBK 发送（统一 UTF-8 字节）、`$obj | ConvertTo-Json` 管道枚举把哈希表包成数组且函数返回 byte[] 被展开为 "123 34 ..."（改 `-InputObject` + 前置逗号 `,`）。
- `docker exec mysql` 密码告警走 stderr 触发 `ErrorActionPreference=Stop` → MysqlQuery 过滤告警。
- Testcontainers 与本机 Docker 引擎兼容：引擎 min API 1.40 vs docker-java 默认 1.32 → 测试统一 `DOCKER_HOST=tcp://127.0.0.1:2377`（`deploy/tools/docker-pipe-relay.js` 命名管道中继）+ `-Dapi.version=1.44`；identity 测试资源内置 `DockerClientProviderStrategy` 补丁类；容器统一 `--log-bin-trust-function-creators=1`。
- JWT 篡改测试曾以「末位替换」偶发不改解码值（1/16）→ 改为翻转签名中位字符。

## 5. 待补验（依赖环境）

- T012：CI 实际运行一次，验证契约/Flyway/ArchUnit 门禁。

## 6. 规格缺口

全部记录于 `specs/001-baseline-platform-spec/gaps.md`（G1~G13），未自行修改任何规格制品。
