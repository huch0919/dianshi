# 实施摘要（M0 基座 + M1 身份与供给 + M2 需求与匹配 + M3 试课与订单）

> 批次：M0~M3 ｜ 状态：M0 除 T012（CI 实际运行）外全部验收；M1/M2/M3 全部任务完成并通过真栈端到端验收（V1 24/24、V2 14/14、V3 23/23） ｜ 规格来源：`specs/001-baseline-platform-spec/`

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
| T026 | 建档/匹配/追问契约测试（含删除 reasons 变异自检） | [X] |
| T027 | `match_result` 状态机（快照只读，仓储无快照修改方法） | [X] |
| T028 | 匹配幂等 `match:{demandNo}:{version}` | [X] E2E 重放同号 |
| T029 | 匹配审计（weights_version + 候选集合） | [X] |
| T030 | `student_profile` + 未成年人守卫 + 监护授权（identity GuardianConsent） | [X] |
| T031 | `demand_profile` 版本化（uk_student_version） | [X] |
| T032 | 建档接口与必填校验 | [X] |
| T033 | ES 召回（学科/学段/模式/预算/geo+半径） | [X] 真实 ES 验收 |
| T034 | 六特征规则打分器（3000/2000/1500/1000/1000/1500 bps） | [X] |
| T035 | 理由生成器（六项齐全、Σ=totalScore、evidence 含数字） | [X] |
| T036 | 冷启动降级（0.5 中性分 + coldStart 标注） | [X] |
| T037 | 追问接口（同快照原样读回） | [X] |
| T038 | 匹配一致性测试（可复现/付费无影响/信用分参与排序） | [X] |
| T110 | 候选不足可放宽建议（409 INSUFFICIENT_TEACHERS + relaxable[]） | [X] |
| T039 | 家长建档页与匹配结果页（理由展开/追问/一键放宽） | [X] mock 冒烟 75 断言 |
| T040 | 试课/下单/退款契约测试（含 platformFeeBps 变异自检） | [X] 13 用例 |
| T041 | `trial_lesson`/`order` 状态机（终态不可逆、REFUNDED→PAID 抛） | [X] |
| T042 | 试课/下单幂等（业务键 trial:{studentNo}:{teacherNo}、order:{demandNo}:{packageLessons}） | [X] |
| T043 | 下单审计（unit_price/platform_fee_bps/fee_tier 快照） | [X] |
| T044 | trial_lesson 表 + uk_student_teacher_discount + 爽约三列 | [X] |
| T045 | 试课预约（档期冲突、明码低价 5 折） | [X] |
| T046 | 排课日历（教师/学生双向冲突） | [X] |
| T047 | order 表锁价（CHECK 800–1200、FeeTierTable T1→1200/T2→1000/T3→800） | [X] |
| T048 | 托管建账+ESCROW_IN 落账 + outbox 事件驱动 IN_ESCROW | [X] |
| T049 | 首课全额退款（trialNo:refund 幂等、重复申请同一 refundNo） | [X] |
| T050 | 试课三方评价（uk_trial_reviewer、三方互不影响） | [X] |
| T051 | 家长试课预约页与下单页（托管说明、模拟支付入托管） | [X] mock 冒烟 115 断言 |
| T109 | 爽约判定与退款比例（10000/5000/CHECK 拒绝其他比例） | [X] |
| T099 | 托管回调（HMAC 验签 401、nonce 防重放、原文落库、金额不符不入账） | [X] 14 用例 |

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
| `mvn -pl matching -am test`（M2 全量） | BUILD SUCCESS，178 测试全绿：platform-common 37、identity 25、catalog 50、demand 21、matching 45（含真实 ES 召回 IT 4 条） |
| `npm run build` + `npm run smoke:mock`（家长端） | vue-tsc 0 错误；75 项断言全过（授权守卫/六特征/Σ 校验/409 放宽/追问一致） |
| `e2e-v1-matching.ps1`（quickstart V1） | 24/24 通过：未成年缺授权 422、4 名教师真实流程入索引、匹配 3-5 位六特征 Σ=totalScore 降序、重复匹配同号同序、追问逐项一致、409+relaxable 一键放宽不改档案版本、audit/match_result 落库 |
| `mvn -pl booking -am test`（M3 全量） | BUILD SUCCESS 全绿：platform-common 37、identity 25、catalog 50、demand 21、settlement 21、booking 70（含 Testcontainers V1~V9 迁移、CHECK 约束、幂等/爽约/评价） |
| `e2e-v3-booking.ps1`（quickstart V3 + 托管） | 23/23 通过：试课 5 折 BOOKED、同师生二次 409、学生时段互斥 409、三方评价一单一评、全额退款幂等（refund_record 仅一条）、下单锁价 totalAmount=课时×单价、platformFeeBps=1200、HMAC 签名回调入账、MQ 事件驱动 IN_ESCROW+escrowTxnNo、重推 duplicate、金额不符 FAILED 不入账、托管 balance=total_in、下单审计快照 |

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

## 5. 本批修复（M2）

- T015 同类问题复发风险：契约要求的 `POST /v1/matches`/`POST /v1/demands` 端点在开发时即与 Controller 同步落地（M1 曾漏 submit 端点）。
- `ErrorCode.INSUFFICIENT_TEACHERS` 422→409（契约 createMatch 仅声明 409）；新增 `DetailBusinessException` + 专用 handler 平铺 `insufficientReason/relaxable`，既有 `handleBusiness` 行为不变。
- V1 E2E 三类脚本陷阱修复：PS5.1 原生参数吞 JSON 内嵌双引号（`ERROR 3140`）→ JSON 列改 `JSON_ARRAY/JSON_OBJECT` 构造；SQL 错误被 `Out-Null` 吞掉 → MysqlQuery 检测 ERROR 显式抛出；哈希表合并键重复异常 → Clone 后覆盖。
- ES `Hit.sort()` 返回 `List<FieldValue>`（elasticsearch-java 8.13.4 API 变化）→ 按 FieldValue 读取 distance。
- IDE 语言服务器向 matching/target 写入 ECJ "Unresolved compilation problems" 产物导致 surefire 0 tests → `mvn clean` 重编译解决。

## 6. 本批修复（M3）

- `TrialService.refundTrial` 对已 REFUNDED 的重复申请曾返回 409——与 T049「重复申请不产生第二条 refund_record」冲突 → 改为幂等重放首次回执（settlement 以 trialNo 幂等），并发推进 0 行时同样返回回执；补 2 个单测锁定。
- E2E 脚本：正则未转义右括号导致 "Too many )'s"（改 -like 通配）；托管回调 HMAC-SHA256 签名（t.nonce.rawBody）在脚本内计算，body 保持纯 ASCII 保证哈希与发送字节一致。
- booking/settlement 模块零测试依赖 → 各自 pom 补 test-scope 依赖（starter-test/testcontainers/flyway/mysql-connector）。
- settlement 事务用 TransactionTemplate 包裹「先台账后账户」，applyDeposit 单条 UPDATE 原子加账（0 行回滚）。

## 7. 待补验（依赖环境）

- T012：CI 实际运行一次，验证契约/Flyway/ArchUnit 门禁。

## 8. 规格缺口

全部记录于 `specs/001-baseline-platform-spec/gaps.md`（G1~G19），未自行修改任何规格制品。
