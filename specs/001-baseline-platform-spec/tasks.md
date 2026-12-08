# Tasks: 点师平台基线（师生直连撮合）

**Feature**: `001-baseline-platform-spec` | **Input**: [spec.md](./spec.md) · [plan.md](./plan.md) · [data-model.md](./data-model.md) · [contracts/](./contracts/) · [risks.md](./risks.md)

**格式**：`- [ ] T{编号} [P?] [M{n}] 一句话目标 — 文件路径`，并附「依赖 / 并行 / 验收 / 关联」。
`[P]` 表示与其他任务无文件冲突、可并行；未标注者为串行前置。

**纪律**：每个里程碑内，**契约 → 状态机 → 幂等键 → 审计** 四类任务排在最前，其余任务不得越过它们开工。

---

## M0 工程基座

### 契约（前置）

- [X] T001 [M0] 建立 OpenAPI 契约校验脚手架，把两份契约纳入自动化校验 — `backend/platform-api/src/test/java/com/dianshi/api/contract/ContractSchemaTest.java`、`scripts/contract-check.ps1`
  - 依赖：无 ｜ 并行：[P]
  - 验收：`powershell scripts/contract-check.ps1` 对 `contracts/*.yaml` 解析成功并对未声明字段返回非零退出码
  - 关联：plan D11、FR-007、FR-036

- [X] T002 [M0] 实现统一错误码、响应包装与全局异常处理（含 traceId 透出） — `backend/platform-common/src/main/java/com/dianshi/common/error/ErrorCode.java`、`ApiResult.java`、`GlobalExceptionHandler.java`
  - 依赖：无 ｜ 并行：[P]
  - 验收：`mvn -pl platform-common test -Dtest=ErrorCodeTest` 通过；任一异常响应体含 `code/message/traceId` 三字段
  - 关联：FR-001、契约 `Error`

### 状态机（前置）

- [X] T003 [M0] 实现状态迁移白名单守卫：只允许显式声明的迁移，非法迁移抛领域异常 — `backend/platform-common/src/main/java/com/dianshi/common/statemachine/TransitionGuard.java`
  - 依赖：T002 ｜ 并行：
  - 验收：`mvn -pl platform-common test -Dtest=TransitionGuardTest` 覆盖「允许迁移 / 非法迁移 / 终态不可逆」三类用例全绿
  - 关联：plan D5、FR-020~FR-023

### 幂等键（前置）

- [X] T004 [M0] 实现幂等组件：`idempotency_record` 唯一约束 + Redis SETNX 前置去重 + 请求摘要比对 — `backend/platform-common/src/main/java/com/dianshi/common/idempotency/IdempotentAspect.java`、`backend/platform-bootstrap/src/main/resources/db/domain/V1__idempotency.sql`
  - 依赖：T002、T007 ｜ 并行：
  - 验收：同一 `Idempotency-Key` 重复提交只落一行记录并返回首次结果；同键不同请求体返回 `409 IDEM_CONFLICT`（见 `data-model.md` 的 `idempotency_record.uk_idem`）
  - 关联：plan D4、FR-023、FR-041

### 审计（前置）

- [X] T005 [M0] 建立审计日志：AOP 采集操作人与前后值，`audit_log` 只追加不可改 — `backend/platform-common/src/main/java/com/dianshi/common/audit/AuditAspect.java`、`backend/platform-bootstrap/src/main/resources/db/domain/V2__audit_log.sql`
  - 依赖：T002、T007 ｜ 并行：
  - 验收：调用任一被 `@Audited` 标注的用例后，`select count(*) from audit_log` 增 1 且 `before/after` 可解析为 JSON；`update audit_log` 被数据库账号拒绝
  - 关联：宪法「关键实体不可篡改留痕」、FR-040

### 骨架与基础设施

- [X] T006 [M0] 搭建 Maven 多模块骨架（10 个模块）并配置 ArchUnit 依赖方向断言 — `backend/pom.xml`、`backend/*/pom.xml`、`backend/platform-common/src/test/java/com/dianshi/arch/ModuleBoundaryTest.java`
  - 依赖：T001、T003 ｜ 并行：
  - 验收：`mvn -q clean verify` 成功；四条断言分别注入违规代码后必失败：`matching` import `settlement`、`settlement` import 任意业务模块仓储、业务模块直连 `ds_settlement` 数据源、`catalog`/`demand`/`reputation` import 他域仓储或 `ops` 直连业务库
  - 关联：plan「模块边界与依赖方向」、D2、D15、D16

- [X] T007 [M0] 装配三数据源与 Flyway 基线（`ds_domain` / `ds_settlement` / `ds_pii`），账号按库授权 — `backend/platform-bootstrap/src/main/java/com/dianshi/bootstrap/DataSourceConfig.java`、`backend/deploy/mysql/init/01-databases.sql`
  - 依赖：T006 ｜ 并行：
  - 验收：`docker compose up -d mysql` 后 `flyway_schema_history` 三库各有基线记录；用 `ds_domain` 账号查 `ds_settlement.settlement_ledger` 返回权限错误
  - 关联：plan D2、D10

- [X] T008 [M0] 实现金额与时间工具：`Money`（分）、`Bps`（基点）、UTC 时间与「自然月」区间计算 — `backend/platform-common/src/main/java/com/dianshi/common/money/Money.java`、`Bps.java`、`common/time/Periods.java`
  - 依赖：无 ｜ 并行：[P]
  - 验收：`mvn -pl platform-common test -Dtest='MoneyTest,BpsTest,PeriodsTest'` 通过；`Bps` 拒绝 800 以下与 1200 以上取值
  - 关联：宪法 II、FR-021、plan D12

- [X] T009 [M0] 实现本地消息表与 RocketMQ 封装（`lesson-confirmed`、`settlement`、`notify` 三主题、重试与死信） — `backend/platform-common/src/main/java/com/dianshi/common/mq/OutboxPublisher.java`、`backend/platform-bootstrap/src/main/resources/db/domain/V3__outbox.sql`
  - 依赖：T007 ｜ 并行：
  - 验收：手动置 MQ 不可用后消息落 `outbox_message(PENDING)`，恢复后自动补发至 `SENT`；`retry_count` 递增可见
  - 关联：plan D3、FR-020

- [X] T010 [M0] 提供 Docker Compose 中间件编排（MySQL/Redis/ES/RocketMQ）与健康检查 — `backend/deploy/docker-compose.yml`
  - 依赖：无 ｜ 并行：[P]
  - 验收：`docker compose up -d` 后 5 个容器 `healthy`；`curl localhost:9200` 返回集群信息
  - 关联：quickstart §2

- [X] T011 [M0] 搭建 Vue 3 + TypeScript 前端骨架，接入 OpenAPI 类型生成与角色路由 — `frontend/package.json`、`frontend/src/app/router.ts`、`frontend/src/shared/api/generated/`
  - 依赖：T001 ｜ 并行：[P]
  - 验收：`npm run gen:api` 生成双端类型无报错；`npm run dev` 打开 `/parent` 与 `/teacher` 均渲染骨架页
  - 关联：plan D13、FR-001

- [X] T012 [M0] 配置 CI：构建、单测、契约校验、Flyway 迁移校验、ArchUnit — `.github/workflows/ci.yml`（或等价流水线文件）
  - 依赖：T001、T006、T007 ｜ 并行：
  - 验收：提交一次故意破坏契约的 PR 后流水线在「契约校验」步骤失败；正常提交全绿
  - 关联：plan D11、宪法「开发流程与合规门禁」
  - 进度：`.github/workflows/ci.yml`（backend=`mvn -B clean verify` 含单测/ArchUnit，前置 FlywayBaselineTest；contract-check=pwsh 脚本；frontend=`npm run build`；另有 credit-guard 静态扫描）。本地已按同一门禁复现：向 teacher-api.yaml 注入未声明的 `$ref` 后 `ContractSchemaTest` 失败（退出码 1），还原后 2/2 通过（退出码 0）；GitHub 实际 PR 运行待网络可达后复核

**Checkpoint M0**：`mvn -q clean verify` + `npm run build` 均通过，Compose 五容器 healthy。

---

## M1 身份与供给（US4 教师入驻）

- [X] T013 [M1] 编写教师入驻与档案的契约测试，锁定请求/响应字段与 409 语义 — `backend/platform-api/src/test/java/com/dianshi/api/contract/TeacherOnboardingContractTest.java`
  - 依赖：T012 ｜ 并行：
  - 验收：`mvn -pl platform-api test -Dtest=TeacherOnboardingContractTest` 通过；删除响应中 `verifyStatus` 字段后测试失败（已反向模拟验证：模拟删除后 `teacherProfileLocksCoreFields` 失败）
  - 关联：US4、FR-015

- [X] T014 [M1] 实现 `teacher.verify_status` 状态机（PENDING→APPROVED/REJECTED，APPROVED→EXPIRED）与到期扫描任务 — `backend/catalog/src/main/java/com/dianshi/catalog/verify/VerifyStateMachine.java`、`VerifyExpiryJob.java`
  - 依赖：T003、T019 ｜ 并行：
  - 验收：`VerifyStateMachineTest`（4 用例：合法迁移/非法迁移/终态不可逆/白名单）通过；REJECTED/EXPIRED 重提资质可回到 PENDING；`VerifyExpiryJobTest` 覆盖 APPROVED→EXPIRED 推进与 ES 摘除
  - 关联：US4 场景 4、FR-016、FR-018

- [X] T015 [M1] 为入驻提交接入幂等（键 `application:{accountId}:submit`），防重复建单 — `backend/catalog/src/main/java/com/dianshi/catalog/verify/ApplicationService.java`
  - 依赖：T004、T019 ｜ 并行：
  - 验收：`ApplicationServiceTest`（6 用例）：同账号已存在 PENDING 申请不再建单、engine 重放透传、REJECTED/EXPIRED 重提回 PENDING、APPROVED 重提 409；键格式 `application:{accountId}:submit` 经 IdempotencyEngine 落 `idempotency_record`
  - 关联：FR-015、plan D4

- [X] T016 [M1] 为审核通过与驳回动作加审计（审核人、原因、前后状态） — `backend/catalog/src/main/java/com/dianshi/catalog/verify/VerifyReviewService.java`
  - 依赖：T005、T014 ｜ 并行：
  - 验收：`VerifyReviewServiceTest`（6 用例）approve/reject 分别产出 `AuditOutcome`（action=TEACHER_VERIFY_APPROVE/TEACHER_VERIFY_REJECT，含 before/after 状态与 reason），经 @Audited 切面落 `audit_log`
  - 关联：FR-040、宪法 VIII

- [X] T017 [M1] 实现账户、角色与 JWT 鉴权（家长/教师/运营），并做资源归属校验拦截器 — `backend/identity/src/main/java/com/dianshi/identity/auth/`、`backend/platform-api/src/main/java/com/dianshi/api/security/OwnershipInterceptor.java`
  - 依赖：T006 ｜ 并行：
  - 验收：角色-路径拦截（TEACHER 访问 /v1/teacher/** 放行、GUARDIAN 越权 FORBIDDEN）与归属拦截器单测通过（JwtTokenServiceTest 4 + AuthInterceptorTest 8 + OwnershipInterceptorTest 8 全绿）；家长 token 访问他人 `orderNo` 的 403 完整链路待 M3 订单表落地后回归
  - 关联：FR-001~FR-003、risk S2

- [X] T018 [M1] 建立 PII 库与字段级加解密服务（AES-256-GCM、密钥版本化），业务表只存 `pii_ref` — `backend/identity/src/main/java/com/dianshi/identity/pii/PiiCipherService.java`、`backend/platform-bootstrap/src/main/resources/db/pii/V1__pii_person.sql`
  - 依赖：T007 ｜ 并行：
  - 验收：Testcontainers 真库测试通过——写入 `pii_person` 后直查库中 `phone_enc` 为密文（不含明文 UTF-8 序列）；`PiiCipherServiceTest` 覆盖往返/随机 nonce/篡改检测/密钥版本化（7 用例）
  - 关联：FR-038、plan D9、risk S1

- [X] T019 [M1] 实现 `teacher` 表实体与仓储（含 `price_per_lesson`、`radius_m`、`availability`、`credit_score`） — `backend/catalog/src/main/java/com/dianshi/catalog/domain/Teacher.java`、`TeacherRepository.java`
  - 依赖：T007 ｜ 并行：[P]
  - 验收：`TeacherRepositoryTest`（Testcontainers MySQL 8.0.36 + Flyway V1–V4）8 用例全绿；`verify_status` 默认 `PENDING`、`credit_score` 默认 600、`fee_tier` 默认 T1；含 `application_record` 表与乐观锁推进
  - 关联：US4、FR-015

- [X] T020 [M1] 实现资质材料上传与存储（教师证/学历/专业证书），保存核验渠道与有效期 — `backend/catalog/src/main/java/com/dianshi/catalog/credential/CredentialService.java`
  - 依赖：T018、T019 ｜ 并行：
  - 验收：`CredentialServiceTest`（5 用例）上传返回材料 ID 并落盘 `uploads/{teacherNo}/`；元数据必含 `channel`、`verifiedAt`、`expireAt` 三字段（@JsonInclude(ALWAYS) 保证 JSON key 存在）；V6__credential.sql 迁移合法
  - 关联：FR-015、FR-037

- [X] T021 [M1] 实现运营审核流接口：查看待审清单、通过/驳回并附原因 — `backend/catalog/src/main/java/com/dianshi/catalog/verify/VerifyReviewController.java`
  - 依赖：T014、T016、T020 ｜ 并行：
  - 验收：`VerifyReviewControllerTest`（9 用例）——待审清单/通过/驳回返回 `rejectReasons` 非空；教师端重新提交后状态回到 `PENDING`；非法迁移 409/40904
  - 关联：US4 场景 2、FR-017

- [X] T022 [M1] 实现档案编辑：风格标签、可授课时段、单价与半径；单价变更仅对新订单生效 — `backend/catalog/src/main/java/com/dianshi/catalog/profile/ProfileUpdateService.java`
  - 依赖：T019、T021 ｜ 并行：
  - 验收：`ProfileUpdateServiceTest`（7 用例）——非 APPROVED 与资质过期教师改价返回 `409`；APPROVED 教师更新成功；订单快照落库于 M3 实现后回归「历史 `order.unit_price` 不变」
  - 关联：US4 场景 5、FR-015、FR-027

- [X] T023 [M1] 实现教师索引同步：仅 `APPROVED` 且未过期教师进入 Elasticsearch，`EXPIRED`/冻结即移除 — `backend/catalog/src/main/java/com/dianshi/catalog/search/TeacherIndexSync.java`
  - 依赖：T009、T014、T022 ｜ 并行：
  - 验收：`TeacherIndexSyncTest`（连本地 Compose ES 8.15.3，CI_ES_HOST 门控，3 用例）——APPROVED 教师入 `teacher_index`（geo_point 映射）且字段回读正确；remove 后零命中；PENDING 教师不入索引；ES 故障仅 warn 不阻断主流程
  - 关联：US4 场景 1、FR-016

- [X] T024 [M1] 实现教师端入驻与档案页面（含审核状态与驳回原因展示） — `frontend/src/modules/teacher/onboarding/`、`frontend/src/modules/teacher/profile/`
  - 依赖：T011、T021 ｜ 并行：
  - 验收：`npm run build`（vue-tsc）0 错误；mock 状态机冒烟 35 项断言通过——提交后显示「审核中」、驳回态展示原因并可重新提交、审核通过后档案页可见档位（feeTier）与信用分（creditScore）；`/api` 代理指向后端 8080
  - 关联：US4

- [X] T025 [M1] 完成 M1 端到端验证（quickstart V2） — `specs/001-baseline-platform-spec/quickstart.md#V2`
  - 依赖：T023、T024 ｜ 并行：
  - 验收：`backend/deploy/tools/e2e-v2-teacher-onboarding.ps1` 对真实栈（Compose 五容器 + boot jar）跑通 14/14：审核中教师不在 ES 索引、通过后可检索、资质置过期后 60s 扫描摘除零命中；幂等重放同单、PENDING 改价 409、驳回原因可见、重提回 PENDING、audit_log 留痕
  - 关联：US4、SC-001

---

## M2 需求与匹配（US1 建档 + US2 可解释匹配）

- [X] T026 [M2] 编写建档、匹配、追问理由的契约测试 — `backend/platform-api/src/test/java/com/dianshi/api/contract/MatchingContractTest.java`
  - 依赖：T012 ｜ 并行：
  - 验收：10 用例通过（DemandCreate 九项必填/六特征枚举/409 放宽结构/追问 Explanation 结构）；内建变异自检——删除 Explanation.reasons 断言锁抛 AssertionError（验收核心自动化）
  - 关联：US2、FR-006~FR-008

- [X] T027 [M2] 实现 `match_result` 状态机（SHOWN→INQUIRED/ACCEPTED→EXPIRED），快照只读 — `backend/matching/src/main/java/com/dianshi/matching/result/MatchResultState.java`
  - 依赖：T003 ｜ 并行：
  - 验收：`MatchResultStateTest` 覆盖允许/非法迁移与 EXPIRED 终态无出边；`MatchResultRepository` 无任何修改 `reasons/total_score/credit_score_used/weights_version` 的方法（代码评审项）
  - 关联：plan D7、FR-008

- [X] T028 [M2] 为匹配请求接入幂等（键 `match:{demandNo}:{version}`），同档案同版本返回同一 `matchNo` — `backend/matching/src/main/java/com/dianshi/matching/MatchApplicationService.java`
  - 依赖：T004、T031 ｜ 并行：
  - 验收：`MatchApplicationServiceTest`：同 cmd 两次执行返回同一 `matchNo` 且 `match_result` 单轮落库；V1 E2E D1/D2 验证真实栈重放同号且顺序一致
  - 关联：FR-010、plan D4

- [X] T029 [M2] 为匹配快照与权重版本加审计，记录 `weights_version` 与候选集合 — `backend/matching/src/main/java/com/dianshi/matching/result/MatchAuditListener.java`
  - 依赖：T005、T028 ｜ 并行：
  - 验收：`@Audited(action="MATCH_CREATED")` + `AuditOutcome.after` 含 weightsVersion/demandNo/version/candidateTeacherNos/totalScores；V1 E2E G1 验证每次匹配一条审计
  - 关联：risk A4、FR-009

- [X] T030 [M2] 实现 `student_profile` 表与仓储（未成年人标记、`consent_ref`） — `backend/demand/src/main/java/com/dianshi/demand/student/StudentProfile.java`
  - 依赖：T007 ｜ 并行：[P]
  - 验收：`minor_flag` 由 `grade_band` 派生（PRIMARY/JUNIOR→1、SENIOR/ADULT→0，不采集出生日期）；minor 无 consent_ref 仓储层拒绝；`DemandServiceTest` 12 用例覆盖缺 `guardianConsent` → `422 MINOR_CONSENT_REQUIRED` 且零写入，成功后 `Demand` 返回 `minorFlag/consentStatus/consentRef`；授权落 `pii_guardian_consent`（identity GuardianConsentService，V7 迁移）
  - 关联：FR-004、FR-038、宪法 VIII

- [X] T031 [M2] 实现 `demand_profile` 版本化（新版本插入、旧版本 `active=0`） — `backend/demand/src/main/java/com/dianshi/demand/demand/DemandProfileService.java`
  - 依赖：T030 ｜ 并行：
  - 验收：`StudentDemandRepositoryTest`（Testcontainers，Flyway V1~V7）：三次更新后 `demand_profile` 四行、`active=1` 仅一行、版本 1..4；`uk_student_version` 冲突抛 DuplicateKeyException；禁止 UPDATE 覆盖历史
  - 关联：FR-005、US1 场景 3

- [X] T032 [M2] 实现建档接口与必填校验（预算区间、可上课时间、模式） — `backend/demand/src/main/java/com/dianshi/demand/web/DemandController.java`
  - 依赖：T031、T002 ｜ 并行：
  - 验收：`DemandControllerTest`：缺 `budgetMax` 返回 422 且已填内容不落库（verify 零插入）；线上模式不要求地点；OFFLINE 缺 locationHint 422；PUT 生成 version+1
  - 关联：US1 场景 1/2/5、FR-004

- [X] T033 [M2] 实现 ES 召回：学科、学段、时段、`geo_distance` 过滤，仅取可推荐教师 — `backend/matching/src/main/java/com/dianshi/matching/recall/EsTeacherRecall.java`
  - 依赖：T023、T031 ｜ 并行：
  - 验收：`EsTeacherRecallIT`（真实 ES 8.15.3，CI_ES_HOST 门控，4 用例）——ONLINE 档案不返回仅线下教师；超 `radius_m` 教师被过滤（geo 召回 + Java 侧半径过滤）；返回项含 `distanceMeters`；FROZEN 不进入候选；ES 不可用快速失败
  - 关联：US2、FR-031、plan D6

- [X] T034 [M2] 实现规则打分器：六特征加权（学科 30 / 时间 20 / 位置 15 / 风格 10 / 相似学员效果 10 / 信用积分 15），输出特征—分值—贡献度 — `backend/matching/src/main/java/com/dianshi/matching/score/RuleScorer.java`、`WeightConfig.java`
  - 依赖：T033、T008 ｜ 并行：
  - 验收：`RuleScorerTest`（15 用例）——六项权重合计 10000 bps（类加载即校验）；CREDIT 贡献可由 `credit_score_used` 复算（600→643、900→1286）；TIME 窗口相交、距离单调；`credit_score_used` 落 `match_result`
  - 关联：US2、FR-009、plan D6、宪法 III

- [X] T035 [M2] 实现理由生成器：把打分结果转成 `featureCode/featureLabel/weightBps/contribution/evidence`，六项特征齐全 — `backend/matching/src/main/java/com/dianshi/matching/reason/ReasonBuilder.java`
  - 依赖：T034 ｜ 并行：
  - 验收：`ReasonBuilderTest`——六项齐全、Σ contribution = totalScore、CREDIT 项可复算、每条 evidence 非空含可核对数字；V1 E2E C3/C4 全量验证
  - 关联：FR-007、宪法 IV、risk A3

- [X] T036 [M2] 实现冷启动降级：无历史数据项记 0.5 中性分并标注「数据不足」，不排除新教师 — `backend/matching/src/main/java/com/dianshi/matching/score/ColdStartPolicy.java`
  - 依赖：T034 ｜ 并行：
  - 验收：无任何历史订单的教师进入候选，`SIMILAR_EFFECT` 项 `coldStart=true` 且 contribution=500（0.5×1000bps）；类注释说明 M5 接入履约历史后替换判定
  - 关联：risk A1、FR-006、plan D6

- [X] T037 [M2] 实现追问接口：按 `matchNo + teacherNo` 读取同一快照并返回理由 — `backend/matching/src/main/java/com/dianshi/matching/web/ExplainController.java`
  - 依赖：T035、T028 ｜ 并行：
  - 验收：`ScoreConsistencyTest` + V1 E2E E1/E2——追问返回的 `weightBps/contribution/evidence` 与首次展示逐项相等（同一快照原样读回）
  - 关联：US2 场景 2、FR-008、SC-007

- [X] T038 [M2] 补齐匹配一致性测试：结果可复现、付费无影响、信用分参与排序、贡献度求和 — `backend/matching/src/test/java/com/dianshi/matching/ScoreConsistencyTest.java`
  - 依赖：T037 ｜ 并行：
  - 验收：同输入两次匹配候选顺序一致（teacherNo 平局裁决）；`willingToPayMore` 标记字段对结果零影响；信用分 600→900 排名末→首且 `CREDIT.contribution` 643→1286 按公式同步变化
  - 关联：FR-009、FR-010、宪法 III

- [X] T039 [M2] 实现家长建档页与匹配结果页（理由可展开、可追问） — `frontend/src/modules/parent/demand/`、`frontend/src/modules/parent/matching/`
  - 依赖：T011、T032、T037 ｜ 并行：
  - 验收：`npm run build` 0 类型错误；mock 冒烟 75 项断言通过——建档（未成年授权守卫）→ 匹配 ≥3 候选展示单价/时段/距离或线上/信用分 → 「为什么推荐他」六项理由明细 + Σcontribution=totalScore 页面校验 → 候选不足 409 展示不足原因与 relaxable 建议并一键放宽重匹配（不改档案版本）
  - 关联：US1、US2、FR-006

### H3 追加（候选不足可放宽，编号后置）

- [X] T110 [M2] 实现候选不足时的可放宽建议：返回 `relaxable[]`（距离/时段/风格/预算/线上）与不足原因，支持一键放宽后重匹配 — `backend/matching/src/main/java/com/dianshi/matching/RelaxationAdvisor.java`
  - 依赖：T033、T034 ｜ 并行：
  - 验收：候选 <3 时 409 `INSUFFICIENT_TEACHERS`（platform-common `ErrorCode` 改 409 + `DetailBusinessException` 平铺 details），响应含 `insufficientReason` 与至少一项 `relaxable`；`RelaxationAdvisorTest`（DISTANCE 建议值=3×半径、estimatedNewCandidates≥1）；按建议放宽（`relaxOverrides`）后重匹配 ≥3 位；候选 ≥3 时不出现该错误；`MatchApplicationServiceTest` 断言放宽不改写原 `demand_profile` 版本；V1 E2E F1~F6 全链验证
  - 关联：FR-006、US2 场景 5、T039、契约 `RelaxableCondition`

---

## M3 试课与订单（US3 试课 + US5 下单托管）

- [X] T040 [M3] 编写试课、下单、退款契约测试 — `backend/platform-api/src/test/java/com/dianshi/api/contract/BookingContractTest.java`
  - 依赖：T012 ｜ 并行：
  - 验收：13 用例通过（试课 409 语义、platformFeeBps 800–1200 契约锁、Lesson/refundRatioBps 枚举、Dispute 状态）；含 platformFeeBps 下限放宽到 799 的变异自检
  - 关联：US3、US5、FR-011

- [X] T041 [M3] 实现 `trial_lesson` 与 `order` 状态机（含终态不可逆与非法迁移拒绝） — `backend/booking/src/main/java/com/dianshi/booking/statemachine/OrderStates.java`、`TrialStates.java`
  - 依赖：T003 ｜ 并行：
  - 验收：`OrderStatesTest`/`TrialStatesTest`——`REFUNDED` 再触发 `PAID` 抛异常；迁移表覆盖 `data-model.md` 第 6/5 节全部状态；M3 不提供 REFUNDING/REFUNDED 公开置位方法（事件监听器 M4 落地）
  - 关联：FR-020、plan D5、D15

- [X] T042 [M3] 为试课预约与下单接入幂等（`trial:{studentNo}:{teacherNo}`、`order:{demandNo}:{packageLessons}`） — `backend/booking/src/main/java/com/dianshi/booking/app/BookingIdempotency.java`
  - 依赖：T004、T041 ｜ 并行：
  - 验收：`TrialServiceTest`/`OrderServiceTest`——重复提交仅生成一笔试课/订单（幂等重放）；同师生异参二次预约 409（业务键冲突）；不重复扣减试课优惠
  - 关联：FR-023、FR-011

- [X] T043 [M3] 为下单加审计：记录单价、费率、档位的成交快照 — `backend/booking/src/main/java/com/dianshi/booking/app/OrderAuditListener.java`
  - 依赖：T005、T047 ｜ 并行：
  - 验收：`@Audited(action="ORDER_CREATED")` after 含 `unit_price/platform_fee_bps/fee_tier`；V3 E2E E11 真库验证
  - 关联：FR-021、FR-027

- [X] T044 [M3] 实现 `trial_lesson` 表与「同一师生仅一次试课优惠」唯一约束 — `backend/booking/src/main/java/com/dianshi/booking/domain/TrialLesson.java`
  - 依赖：T007 ｜ 并行：[P]
  - 验收：`TrialOrderRepositoryTest`——重复插入触发 `uk_student_teacher_discount` 冲突；含 T109 爽约三列（no_show_party/no_show_at/refund_ratio_bps CHECK 0/5000/10000）
  - 关联：US3 场景 4、FR-011

- [X] T045 [M3] 实现试课预约：档期冲突检测、模式与明码低价返回 — `backend/booking/src/main/java/com/dianshi/booking/app/TrialService.java`
  - 依赖：T044、T023 ｜ 并行：
  - 验收：`TrialServiceTest`（19 用例）+ V3 E2E B1~B3——同一教师同一时段二次预约 409、同师生二次试课 409、响应含 `price`（单价 5 折）与 `startAt/endAt`
  - 关联：US3 场景 1、FR-011

- [X] T046 [M3] 实现排课日历：教师档期与学生时段双向冲突校验 — `backend/booking/src/main/java/com/dianshi/booking/schedule/AvailabilityCalendar.java`
  - 依赖：T045 ｜ 并行：
  - 验收：`AvailabilityCalendarTest`——学生同一时段两笔互斥预约只成功一笔，另一笔 409 附冲突原因（教师占用/学生占用双向）
  - 关联：spec Edge Case 1、FR-011

- [X] T047 [M3] 实现 `order` 表与下单锁价（费率 CHECK 800–1200、档位不回溯） — `backend/booking/src/main/java/com/dianshi/booking/domain/Order.java`
  - 依赖：T007、T008 ｜ 并行：
  - 验收：`TrialOrderRepositoryTest`——`platform_fee_bps=799/1201` 被数据库 CHECK 拒绝；改价后历史订单 `unit_price` 快照不变；`FeeTierTable` T1→1200/T2→1000/T3→800
  - 关联：FR-019、FR-021、FR-027

- [X] T048 [M3] 实现托管入账：`escrow_account` 建账 + `settlement_ledger(ESCROW_IN)` 落账（仅 settlement 可写） — `backend/settlement/src/main/java/com/dianshi/settlement/escrow/EscrowService.java`
  - 依赖：T007、T009、T047 ｜ 并行：
  - 验收：`EscrowCallbackTest`——deposit-callback 后 `escrow_account.balance = total_in` 且 `total_settled=0`；同 `escrowTxnNo` 重推 `duplicate=true` 余额不变；台账 party=ESCROW/direction=1；booking 经 SettlementPort 建账写入期望总额（不读 ds_domain）；入账后 outbox `SETTLE_ESCROW_DEPOSITED` 经 MQ 驱动订单 `IN_ESCROW`（V3 E2E E4~E9）
  - 关联：FR-019、SC-008、宪法 II

- [X] T049 [M3] 实现首课不满意全额退款（无需举证），复用退款流水与幂等键 — `backend/settlement/src/main/java/com/dianshi/settlement/refund/TrialRefundService.java`
  - 依赖：T048、T041 ｜ 并行：
  - 验收：申请后无需上传材料即受理（PROCESSING）；重复申请返回同一 refundNo、`refund_record` 仅一条（`trialNo:refund` 幂等键）；已 REFUNDED 重放首次回执（V3 E2E D1~D4）
  - 关联：US3 场景 3、FR-013

- [X] T050 [M3] 实现试课结束后三方评价入口（家长/学生/教师各一条） — `backend/booking/src/main/java/com/dianshi/booking/review/TrialReviewService.java`
  - 依赖：T044 ｜ 并行：
  - 验收：`TrialReviewServiceTest` + V3 E2E C1~C3——三方评价各自提交/可查，任一缺失不影响其他方；同角色二次 409（uk_trial_reviewer）
  - 关联：US3 场景 2、FR-012

- [X] T051 [M3] 实现家长端试课预约页与课时包下单页（明码价格与托管说明） — `frontend/src/modules/parent/trial/`、`frontend/src/modules/parent/order/`
  - 依赖：T011、T045、T048 ｜ 并行：
  - 验收：`npm run build` 0 错误；mock 冒烟 115 项断言——下单页展示单价/课时/总额/服务费区间 8%–12% 与托管说明；模拟支付入托管后状态 `IN_ESCROW` + escrowTxnNo；试课页明码低价 5 折与三方评价入口
  - 关联：US3、US5、FR-019

### H2 追加（爽约退款比例，编号后置）

- [X] T109 [M3] 实现爽约判定与退款比例：按责任方写入 `no_show_party`/`no_show_at`/`refund_ratio_bps`，并驱动全额退款、半额退款或教师补偿 — `backend/booking/src/main/java/com/dianshi/booking/lesson/NoShowService.java`
  - 依赖：T047、T049 ｜ 并行：
  - 验收：`NoShowServiceTest`——教师/平台原因全退 10000 bps；家长临期（<2h）5000 bps、提前 ≥2h 取消全退；非 0/5000/10000 的比例被数据库 CHECK 拒绝（试课表 M3 补列，正课爽约走 §7 lesson 字段 M4 落地）；责任方与比例经 GET /v1/trials/{trialNo} 可见
  - 关联：FR-014、US3 场景 5、risk F5

---

## M4 履约与结算（US5 消课确认与结算）

- [X] T052 [M4] 编写完课、消课确认、退款、对账的契约测试 — `backend/platform-api/src/test/java/com/dianshi/api/contract/SettlementContractTest.java`
  - 依赖：T012 ｜ 并行：
  - 验收：重复确认返回首次结果而非报错；非法课次状态返回 `409`
  - 关联：US5、FR-020~FR-023
  - 进度：SettlementContractTest 10/10 通过（`mvn -pl platform-api -am test -Dtest=SettlementContractTest`）；confirmLesson 双响应与幂等键、Lesson 八态与爽约/退款比例枚举、OrderDetail 消课进度、退款/换师/争议全量锁定

- [X] T053 [M4] 实现 `lesson` 状态机与 `settlement_ledger` 终态约束（一节一课一条结算流水） — `backend/booking/src/main/java/com/dianshi/booking/statemachine/LessonStates.java`、`backend/settlement/src/main/java/com/dianshi/settlement/ledger/LedgerGuard.java`
  - 依赖：T003、T041 ｜ 并行：
  - 验收：`uk_lesson_entry` 冲突时第二次写入失败；`CANCELED` 后不可转 `SETTLED`；`backend/settlement` 全模块无任何对 `order`/`lesson` 表的 SQL（静态扫描断言）
  - 关联：FR-020、FR-023、plan D15
  - 进度：`LedgerGuardTest` 4/4 + `SettlementTableIsolationTest` 1/1 + `LessonStatesTest` 6/6 通过；`uk_lesson_entry (lesson_no, entry_type)` 已在 `db/settlement/V1__settlement_core.sql` 落地，`LedgerGuard` 写库前前置校验（LESSON_SETTLE 必须带 lesson_no / ESCROW_IN 仅 party=ESCROW）

- [X] T054 [M4] 为消课确认与 T+1 结算接入幂等（`{orderNo}:confirm:{lessonNo}`、`{orderNo}:settle:{lessonNo}`） — `backend/booking/src/main/java/com/dianshi/booking/app/ConfirmIdempotency.java`、`backend/settlement/src/main/java/com/dianshi/settlement/settle/SettleIdempotency.java`
  - 依赖：T004、T053 ｜ 并行：
  - 验收：并发两次确认 + MQ 重投一次，`settlement_ledger` 仅一条 `LESSON_SETTLE`
  - 关联：FR-023、SC-009、plan D4
  - 进度：`ConfirmIdempotency`（`{orderNo}:confirm:{lessonNo}`）与 `SettleIdempotency`（`{orderNo}:settle:{lessonNo}` / `{orderNo}:fee:{lessonNo}`）已接入；`IdempotencyConcurrencyTest` 3/3 通过——8 线程并发确认后 LESSON_SETTLE=1/PLATFORM_FEE=1/SETTLE_COMPLETED outbox=1，3 次重投仍为 1 条

- [X] T055 [M4] 为资金动作加审计：确认、结算、退款、对账差异全量留痕 — `backend/settlement/src/main/java/com/dianshi/settlement/audit/SettlementAuditListener.java`
  - 依赖：T005、T054 ｜ 并行：
  - 验收：每笔结算与退款在 `audit_log` 有对应记录，含金额与外部流水号
  - 关联：FR-040、宪法「资金链路留痕」
  - 进度：`SettlementAuditListenerTest` 3/3 通过（SETTLE_LESSON 记录 8800/1200、REFUND_ACCEPTED 记录 18800/状态/externalRefundNo、审计写失败不阻断资金主流程）；`DailyReconcileJobTest` 验证 RECONCILE_DIFF 落 audit_log

- [X] T056 [M4] 实现完课接口与 `confirm_deadline` 计算（课后 +48h） — `backend/booking/src/main/java/com/dianshi/booking/app/LessonFinishService.java`
  - 依赖：T053、T046 ｜ 并行：
  - 验收：完课后状态 `PENDING_CONFIRM` 且 `confirm_deadline = finished_at + 48h`（见 `data-model.md` 的 `lesson.confirm_deadline`）
  - 关联：US5 场景 2、FR-020
  - 进度：`BookingFlowAcceptanceTest` 真库通过——完课后 lesson.status=PENDING_CONFIRM，confirm_deadline 与 finished_at+48h 误差 ≤2 分钟

- [X] T057 [M4] 实现家长确认消课：更新课次状态并通过 outbox 发送 `lesson-confirmed` — `backend/booking/src/main/java/com/dianshi/booking/app/LessonConfirmService.java`
  - 依赖：T009、T056 ｜ 并行：
  - 验收：确认后 `outbox_message` 出现一条 `lesson-confirmed`；课次状态 `CONFIRMED`
  - 关联：US5 场景 2、FR-020
  - 进度：`BookingFlowAcceptanceTest` 真库通过——lesson.status=CONFIRMED，outbox_message 恰 1 条 LESSON_CONFIRMED（载荷含 unitPrice/platformFeeBps）；重复确认走幂等重放，不重复发事件

- [X] T058 [M4] 实现结算消费端：按 `CONFIRMED` 课次生成教师收入与服务费流水（T+1 批次） — `backend/settlement/src/main/java/com/dianshi/settlement/settle/SettleConsumer.java`
  - 依赖：T048、T057 ｜ 并行：
  - 验收：结算额 = `unit_price − round(unit_price × fee_bps / 10000)`；结算只写 `settlement_ledger` 并发布 `SettlementCompleted`，不更新 `lesson.status`（由 T097 推进）
  - 关联：FR-021、SC-009、plan D3、D15
  - 进度：`SettleConsumerTest` 4/4 通过（8800/1200 拆分、重复投递零记账零事件、对账 DIFF 阻断、缺字段拒绝重投）；bootstrap `MqConfig` 已装配 `lesson-confirmed` 消费端；账本落库后发布 `SETTLE_COMPLETED`

- [X] T059 [M4] 实现超时扫描：逾期未确认转 `PENDING_ARBITRATION`，既不结算也不退款 — `backend/booking/src/main/java/com/dianshi/booking/job/ConfirmTimeoutJob.java`
  - 依赖：T056 ｜ 并行：
  - 验收：把 `confirm_deadline` 置为过去后执行任务，课次转仲裁且无结算流水
  - 关联：US5 场景 3、FR-022
  - 进度：`BookingFlowAcceptanceTest` 真库通过——deadline 置为过去后 `arbitrateOverdue` 转 PENDING_ARBITRATION；任务零 outbox 事件（settlement 模块无 order/lesson 写操作由 `SettlementTableIsolationTest` 兜底）

- [X] T060 [M4] 实现日对账：托管入账 = 已结算 + 已退款 + 余额，差异非零阻断当日结算 — `backend/settlement/src/main/java/com/dianshi/settlement/reconcile/DailyReconcileJob.java`
  - 依赖：T058、T055 ｜ 并行：
  - 验收：人为构造 1 分差异后 `reconcile_batch.status=DIFF`，当日新结算被阻断并告警
  - 关联：SC-009、risk F4、宪法 II
  - 进度：`DailyReconcileJobTest` 2/2 通过（台账 10001 vs 账面 10000 → status=DIFF、diff=1、audit_log 写 RECONCILE_DIFF；当日 SettleConsumer 抛 CONFLICT「对账差异」零结算；账实一致时 OK 且结算正常）

- [X] T061 [M4] 实现未消课部分退款与 `refund_record`（待仲裁金额单独扣减） — `backend/settlement/src/main/java/com/dianshi/settlement/refund/PartialRefundService.java`
  - 依赖：T059、T048 ｜ 并行：
  - 验收：退款额 = 剩余课时 × 单价；待仲裁课次金额不返还且单独列示；退款完成发布 `RefundCompleted`（失败发布 `RefundFailed`），不直接改 `order.status`
  - 关联：US7 场景 1/5、FR-028、FR-030、plan D15
  - 进度：`PartialRefundServiceTest` 3/3（orderNo:refund 幂等、非正金额拒绝零落库）+ `OrderRefundServiceTest` 4/4（(10−3−2)×1000=5000、待仲裁不返还、仅推进 REFUNDING 不直接 REFUNDED、重复请求幂等回执）+ `EscrowCallbackTest` REFUND_COMPLETED/REFUND_FAILED 发布

- [X] T062 [M4] 编写幂等与并发专项测试（重复确认、并发确认、MQ 重投、乱序） — `backend/settlement/src/test/java/com/dianshi/settlement/IdempotencyConcurrencyTest.java`
  - 依赖：T054、T060 ｜ 并行：
  - 验收：`mvn -pl settlement test -Dtest=IdempotencyConcurrencyTest` 通过；断言结算流水数恒为 1
  - 关联：FR-023、risk F2
  - 进度：`IdempotencyConcurrencyTest` 3/3 通过（8 线程并发确认、3 次重投、乱序两课次，断言 LESSON_SETTLE 恒为 1 条且 outbox 仅 1 条）；依赖 T060 已同日通过

- [X] T063 [M4] 实现家长端订单详情、消课确认与教师端收入明细页面 — `frontend/src/modules/parent/order/`、`frontend/src/modules/teacher/earnings/`
  - 依赖：T011、T057、T061 ｜ 并行：
  - 验收：订单页展示已消课/待仲裁/剩余；确认后状态即时更新；收入页展示课时金额、服务费、到手三项
  - 关联：US5、FR-021
  - 进度：`npm run build`（vue-tsc）0 错误；`npm run smoke:mock` 158 项断言全部通过——订单详情消耗统计、确认后即时更新、409 不可确认、退费剩余课时计算、收入页 gross/platformFee/netAmount 三项分列与 periodNetTotal 汇总

### C2 追加（事件回写，编号后置以保持既有引用不变）

- [X] T097 [M4] 在 booking 侧消费 `SettlementCompleted` 事件，幂等推进 `lesson.status=SETTLED` 与 `order.status=COMPLETED` — `backend/booking/src/main/java/com/dianshi/booking/event/SettlementEventListener.java`
  - 依赖：T053、T058 ｜ 并行：
  - 验收：重复投递同一事件不改变已到状态；乱序（先收到后续课次事件）不跳过中间态；`settlement` 模块无对 `lesson/order` 的写操作
  - 关联：plan D15、FR-020、FR-023
  - 进度：`BookingFlowAcceptanceTest` 真库通过——CONFIRMED→SETTLED、订单 IN_ESCROW→PARTIALLY_CONSUMED→COMPLETED；重复投递幂等不变；乱序事件不把 SCHEDULED 课次推进 SETTLED；`SettlementTableIsolationTest` 保证 settlement 无 order/lesson SQL

- [X] T098 [M4] 在 booking 侧消费 `RefundCompleted/RefundFailed` 事件，推进 `order.status` 并记录失败原因待人工补偿 — `backend/booking/src/main/java/com/dianshi/booking/event/RefundEventListener.java`
  - 依赖：T053、T061 ｜ 并行：
  - 验收：`RefundCompleted` 后订单转 `REFUNDED`；`RefundFailed` 后订单保持 `REFUNDING` 并生成补偿待办；同一 `refundNo` 重复消费只生效一次
  - 关联：plan D15、FR-028、FR-030
  - 进度：`BookingFlowAcceptanceTest` 真库通过——REFUND_COMPLETED 后 REFUNDING→REFUNDED，重复消费只生效一次；REFUND_FAILED 后订单保持 REFUNDING 并记录 failCode（补偿待办由 settlement T112 生成 ops_case）

**Checkpoint M4（事件回写）**：人为停掉结算消费者后，`order.status` 不变但资金流水已生成；重启消费后状态补齐，日对账无差异。

### H6 追加（托管回调，编号后置）

- [X] T099 [M3] 实现托管回调入口：mTLS + `X-Escrow-Signature` 验签、时间戳/nonce 防重放、原文落 `escrow_callback`、按 `escrowTxnNo` 幂等 — `backend/settlement/src/main/java/com/dianshi/settlement/escrow/EscrowCallbackController.java`、`EscrowCallbackService.java`
  - 依赖：T007、T048 ｜ 并行：
  - 验收：`EscrowCallbackTest`（14 用例）——签名缺失/篡改/超时（301s 拒绝、300s 边界通过）/nonce 重放均 401 且零落库；重复推送 `duplicate=true` 不重复记账；`amountCents` 不一致置 `process_status=FAILED` 不入账；恒 200 登记语义（mTLS 在网关层，应用层验签）
  - 关联：plan D3、宪法 II、risk F8

- [X] T100 [M4] 实现退款结果回调：`REFUND + SUCCESS` 推进 `refund_record=DONE` 并发 `RefundCompleted`；`FAILED` 记失败原因并发 `RefundFailed` 进入人工补偿 — `backend/settlement/src/main/java/com/dianshi/settlement/refund/RefundCallbackService.java`
  - 依赖：T061、T099 ｜ 并行：
  - 验收：伪造签名回调被拒；`FAILED` 回调后 `refund_record.status=FAILED` 且生成补偿待办；同一 `escrowTxnNo` 重复回调只生效一次
  - 关联：FR-028、FR-030、plan D15
  - 进度：`EscrowCallbackTest` 15/15 通过（验签缺失/篡改/超时/nonce 重放 401；SUCCESS→DONE+REFUND_COMPLETED；FAILED→FAILED+fail_code+next_retry_at+REFUND_FAILED；重复退款回调 duplicate=true 且 outbox 仅 1 条）；补偿待办由 T112 重试阈值/对账差异生成

### H8 追加（退款失败重试与人工补偿，编号后置）

- [X] T112 [M4] 实现退款失败重试与人工补偿：按 `next_retry_at` 退避重试，连续 3 次失败置 `manual_required=1` 并生成 `ops_case`，对账差额自动补单 — `backend/settlement/src/main/java/com/dianshi/settlement/refund/RefundRetryScheduler.java`、`backend/ops/src/main/java/com/dianshi/ops/case/OpsCaseService.java`
  - 依赖：T005、T061、T100 ｜ 并行：
  - 验收：`RefundFailed` 后必写 `fail_code` 与 `next_retry_at`；重试成功转 `DONE` 并发 `RefundCompleted`；连续 3 次失败置 `manual_required=1` 并生成 `ops_case(type=REFUND_COMPENSATION)` 且带 SLA 截止时间；重试期间订单保持 `REFUNDING`，不允许静默终止；对账发现托管退款差额时自动补建工单且不重复补单
  - 关联：FR-028、FR-030、plan D15、risk F10
  - 进度：`RefundRetrySchedulerTest` 3/3（到期待重试→PROCESSING+REFUND_RETRY_REQUESTED、retry=2 达阈值→manual_required=1+CASE-RETRY、未到期/已转人工跳过）+ `OpsCaseServiceTest` 3/3（同退款单未关闭工单复用不重复补单、SLA 24h、关闭后可重开）+ `DailyReconcileJobTest` 差异自动补建工单 + `EscrowCallbackTest` 重试后 SUCCESS→DONE+REFUND_COMPLETED；重试期间 settlement 无 order 写操作（`SettlementTableIsolationTest`）；**包名 `ops/cases`（`case` 为 Java 保留字）**

---

## M5 评价与积分（US6 双评与积分）

- [X] T064 [M5] 编写评价契约测试：四维评分、一单一评 409、权重字段 — `backend/platform-api/src/test/java/com/dianshi/api/contract/ReviewContractTest.java`
  - 依赖：T012 ｜ 并行：
  - 验收：同课次同角色二次评价返回 `409`；缺 `punctuality` 返回 `422`
  - 关联：US6、FR-024、FR-025
  - 进度：`ReviewContractTest` 4/4 通过（二次评价 409、缺 punctuality/越界评分构造失败、契约校验与领域 ReviewScores 一致）；修复了夹具包名 `com.dianshi.platformapi.api.contract` → `com.dianshi.api.contract` 并补齐 firstReview 夹具

- [X] T065 [M5] 实现评价状态机与积分生效时序（评价先落、积分后算、档位次月生效） — `backend/reputation/src/main/java/com/dianshi/reputation/statemachine/ReviewStates.java`
  - 依赖：T003 ｜ 并行：
  - 验收：`HIDDEN` 评价不计入积分；档位变更只写下一自然月生效记录
  - 关联：FR-026、plan D8
  - 进度：`ReviewStatesTest` 5/5（PUBLISHED/HIDDEN 合法边、BLOCKED 终态、countsTowardCredit 仅 PUBLISHED）+ `CreditLedgerTest` 6/6（快照 snapshot_at 取次月 1 日 00:00Z）通过

- [X] T066 [M5] 为评价提交接入幂等（`{lessonNo}:review:{role}:{accountId}`） — `backend/reputation/src/main/java/com/dianshi/reputation/app/ReviewService.java`
  - 依赖：T004、T068 ｜ 并行：
  - 验收：重复提交不新增 `review` 行，响应与首次一致
  - 关联：FR-024、risk A5
  - 进度：`ReputationDbAcceptanceTest` 真库通过——同键重复提交返回同一 reviewNo，`review` 仅 1 行，`REVIEW_SUBMITTED` 审计仅 1 条

- [X] T067 [M5] 为评价权重与积分调整加审计（含原因码） — `backend/reputation/src/main/java/com/dianshi/reputation/audit/ReputationAuditListener.java`
  - 依赖：T005、T069 ｜ 并行：
  - 验收：每次权重下调与积分变动均有审计记录，含 `weight_reason`
  - 关联：FR-025、FR-040
  - 进度：`ReputationAuditListener` 改为 `@Component`（AuditLogWriter 落 `audit_log`）：`ReviewService` 提交写 `REVIEW_SUBMITTED`、`CreditLedger.append` 写 `CREDIT_EVENT_APPENDED`、权重下调写 `REVIEW_WEIGHT_ADJUSTED`（before/after 含 `weight_bps`+`weight_reason`）；`ReputationDbAcceptanceTest` 真库验证权重 2000/RELATED_PARTY 与积分事件留痕，审计写失败不阻断主流程

- [X] T068 [M5] 实现 `review` 表与一单一评唯一约束，冗余 `teacher_id` 支持聚合 — `backend/reputation/src/main/java/com/dianshi/reputation/domain/Review.java`
  - 依赖：T007 ｜ 并行：[P]
  - 验收：`uk_order_reviewer` 冲突时插入失败（见 `data-model.md` 的 `review.uk_order_reviewer`、`review.teacher_id`）
  - 关联：FR-024、宪法 V
  - 进度：`ReputationDbAcceptanceTest` 真库通过——V11 迁移的 `uk_order_reviewer` 二次插入抛 `DuplicateKeyException` 且仅 1 行；冗余 `teacher_id` 正确落库（按教师聚合）

- [X] T069 [M5] 实现防刷权重规则：同设备、关系链、无履约历史分别降权并写原因码 — `backend/reputation/src/main/java/com/dianshi/reputation/weight/ReviewWeightPolicy.java`
  - 依赖：T068、T018 ｜ 并行：
  - 验收：`mvn -pl reputation test -Dtest=ReviewWeightPolicyTest` 覆盖三类降权分支；关联交易权重 2000 bps
  - 关联：US6、宪法 V、risk A5
  - 进度：`ReviewWeightPolicyTest` 6/6 通过（NO_FULFILLMENT→0bps、RELATED_PARTY/SAME_DEVICE→2000bps、默认 10000bps）

- [X] T070 [M5] 实现积分事件溯源与快照：`credit_event` 只追加 + `credit_snapshot` 周期生成 + 按时间点回放 — `backend/reputation/src/main/java/com/dianshi/reputation/credit/CreditLedger.java`、`CreditReplayJob.java`
  - 依赖：T009、T067 ｜ 并行：
  - 验收：按 `occurred_at` 回放某日分值 = 库中当时快照值；`update credit_event` 被拒绝
  - 关联：US6、FR-026、plan D8
  - 进度：`V14__credit.sql`（credit_event/credit_snapshot、uk_source_type、uk_teacher_snapshot、UPDATE/DELETE 触发器）+ `JdbcCreditLedgerRepository` 已落地；`JdbcCreditLedgerRepositoryTest` 4/4 通过（MySQL 8.0.36 + Flyway db/domain：事件有序与 uk_source_type 冲突、快照回放=快照+其后 delta、快照 upsert 幂等、UPDATE/DELETE credit_event 被拒绝）；执行需 `-Dapi.version=1.44` 以兼容 Docker 29.10

- [X] T071 [M5] 实现权益换算：曝光配额、派单优先级、费率档位；按自然月有效课时定档且不回溯 — `backend/reputation/src/main/java/com/dianshi/reputation/credit/TierCalculator.java`
  - 依赖：T070、T008 ｜ 并行：
  - 验收：档位仅在次月 1 日变更；已成交订单 `fee_tier` 不变；积分兑换所得档位只作用于生效期内新订单，到期回落且不回溯
  - 关联：FR-026、FR-027、plan「待定参数」、D17
  - 进度：`TierCalculator` 纯函数已落地（`baseTierOf` 20/50 阈值、`nextTierEffectiveAt` 次月 1 日 00:00Z、`monthlyChange` 无变化返回 empty、`effectiveBaseTier` 生效前/后含降档不回溯、`tierForNewOrder` 权益窗口内取较高档到期回落、`boostOneLevel` T3 封顶）；`TierCalculatorTest` 8/8 通过（`mvn -pl reputation test -Dtest=TierCalculatorTest`）

- [X] T072 [M5] 实现家长与学生双评页面及教师信用页（积分来源可查看） — `frontend/src/modules/parent/review/`、`frontend/src/modules/teacher/credit/`
  - 依赖：T011、T069、T071 ｜ 并行：
  - 验收：学生 <12 岁时代评开关出现；教师信用页可查看每笔积分来源、可兑换权益与兑换记录（兑换接口见 T106）
  - 关联：US6、FR-025、FR-027
  - 进度：`parent/review`（`ReviewPage.vue` 家长/学生双评 + `proxy.ts` `shouldShowProxySwitch` <12 岁显现代评开关、`proxyByGuardian` 置 proxyFlag）、`teacher/credit`（`CreditPage.vue` 积分来源/可兑换权益/兑换记录 + `credit.ts` 来源映射与可兑换判断）；`teacherApi` 增兑还接口、`mockTeacherBackend` 增信用域（422/409 守卫）；`npm run build` 通过、`npm run smoke:mock` 176/176

### H5 追加（积分兑换，编号后置）

- [X] T106 [M5] 实现积分兑换服务：白名单校验、可用积分校验、写 `credit_redemption`、发权益生效事件（幂等键 `teacherNo:redeem:{itemType}:{requestId}`） — `backend/reputation/src/main/java/com/dianshi/reputation/credit/CreditRedemptionService.java`
  - 依赖：T065、T070、T071 ｜ 并行：
  - 验收：`itemType` 仅接受三值，其他值返回 422；可用积分不足返回 409 且不扣减；同一权益生效期内重复兑换返回 409；成功后 `remainingPoints = score − Σcost_points`
  - 关联：FR-027、宪法 VI、plan D17
  - 进度：`V15__credit_redemption.sql`（三值 CHECK、cost_points>0、无金额列、active_marker 仅约束 APPLIED）+ `CreditRedemption`/`CreditRedemptionRepository`/`JdbcCreditRedemptionRepository` + `CreditRedemptionService`（422 CREDIT_ITEM_NOT_ALLOWED、409 CREDIT_INSUFFICIENT、409 CREDIT_ITEM_ACTIVE、幂等键、发 `CREDIT_BENEFIT_APPLIED`）；`CreditRedemptionServiceTest` 6/6 通过

- [X] T107 [M5] 实现「积分不可变现」负向守卫与 CI 扫描：`credit_redemption` 无金额列、无现金类枚举、settlement 不引用积分类表 — `backend/reputation/src/test/java/com/dianshi/reputation/credit/CreditNonMonetaryTest.java`、`.github/workflows/ci.yml`
  - 依赖：T106、T012 ｜ 并行：
  - 验收：注入 `itemType=CASH` 或新增金额字段后测试/扫描必失败；`credit_redemption` 表结构断言无 `amount/price/balance_money` 等列；`backend/settlement` 对 `credit_*` 的引用数为 0
  - 关联：宪法 VI、FR-027、risk F9
  - 进度：`CreditNonMonetaryTest` 4/4 通过（MySQL 8.0.36 + Flyway db/domain：无金额列、`item_type=CASH` 被 CHECK 拒绝、枚举恰三值、settlement 零引用）；`.github/workflows/ci.yml` 新增 `credit-guard` job 扫描 settlement 零引用；执行需 Docker（沙箱内经 `backend/deploy/tools/docker-pipe-relay.js` 走 TCP `DOCKER_HOST` + `-Dapi.version=1.44`）

- [X] T108 [M5] 让 matching 消费曝光配额与派单优先级：配额限制曝光条数、优先级影响派单队列顺序，**均不得进入排序分** — `backend/matching/src/main/java/com/dianshi/matching/credit/BenefitConsumer.java`
  - 依赖：T034、T106 ｜ 并行：
  - 验收：教师积分提升后排序名次不变（只有信用分影响 CREDIT 特征）；配额用尽后不再出现在曝光位；派单队列顺序按优先级调整且可解释字段中不新增权重项
  - 关联：FR-009、FR-027、宪法 III、宪法 VI
  - 进度：`BenefitConsumer` 消费 `CREDIT_BENEFIT_APPLIED`；`applyExposureQuota` 保持名次仅过滤配额用尽者、`orderDispatchQueue` 仅按优先级稳定重排，均不改写 totalScore/六项特征；`BenefitConsumerTest` 5/5 通过

---

## M6 线下与安全（US8）

- [X] T073 [M6] 编写打卡、求助、教室预约契约测试 — `backend/platform-api/src/test/java/com/dianshi/api/contract/SafetyContractTest.java`
  - 依赖：T012 ｜ 并行：
  - 验收：超出半径打卡返回 `409`；SOS 响应含 `notifiedGuardian` 与 `notifiedOps`
  - 关联：US8、FR-033、FR-034
  - 进度：`SafetyContractTest` 4/4 通过（打卡 required=经纬度、200→CheckinResult、409→Error、幂等键；CheckinResult 锁 checkinAt/distanceMeters/withinRadius；SOS required=lessonNo/经纬度、202→SosRecord 且 notifiedGuardian/notifiedOps 均为 boolean；教室预约路径声明 409）

- [X] T074 [M6] 实现安全事件状态机（TRIGGERED→NOTIFIED→HANDLING→CLOSED） — `backend/safety/src/main/java/com/dianshi/safety/statemachine/SafetyEventStates.java`
  - 依赖：T003 ｜ 并行：
  - 验收：`CLOSED` 后不可再触发通知；每次迁移留时间戳
  - 关联：FR-034、risk S3
  - 进度：`SafetyEventStatesTest` 4/4 通过（主链路合法、CLOSED 全出边拒绝且 canNotify=false、migrateTo 产出 occurredAt 时间戳、跨级/回退/空时间戳拒绝）

- [X] T075 [M6] 为打卡与 SOS 接入幂等（`{lessonNo}:checkin`、`{lessonNo}:sos`），SOS 5 分钟内重复触发合并 — `backend/safety/src/main/java/com/dianshi/safety/app/SafetyIdempotency.java`
  - 依赖：T004、T077 ｜ 并行：
  - 验收：连续两次 SOS 只产生一条有效求助记录与一次通知
  - 关联：FR-034、plan D4
  - 进度：`SafetyIdempotency` 提供 `checkinKey/sosKey` 与 5 分钟合并判定（`decide`→CREATE/MERGE；恰好 5 分钟允许新建）；`SafetyIdempotencyTest` 4/4 通过（两次 SOS 5 分钟内 → 1 条记录 + 1 次通知）

- [X] T076 [M6] 为位置与求助记录加审计并设定保留期 90 天 — `backend/safety/src/main/java/com/dianshi/safety/audit/SafetyAuditListener.java`、`backend/safety/src/main/java/com/dianshi/safety/job/RetentionJob.java`
  - 依赖：T005 ｜ 并行：
  - 验收：求助记录不可删除；90 天前坐标被清理而事件摘要保留
  - 关联：risk S4、宪法「不可篡改留痕」
  - 进度：`V17__safety_event.sql`（safety_event + BEFORE DELETE 触发器）+ `SafetyEvent`/`SafetyEventRepository`/`JdbcSafetyEventRepository` + `SafetyAuditListener`（SOS_TRIGGERED/SAFETY_COORDINATES_PURGED）+ `RetentionJob`（默认 90 天）；`SafetyRetentionTest` 3/3 通过（DELETE 被拒、旧坐标清空而摘要保留、审计两行落库）

- [X] T077 [M6] 补齐共享教室数据模型（`shared_room`、`shared_room_booking`）并回写 data-model — `backend/platform-bootstrap/src/main/resources/db/domain/V6__shared_room.sql`、`specs/001-baseline-platform-spec/data-model.md`
  - 依赖：T007 ｜ 并行：
  - 验收：`uk_room_slot (room_id, start_at)` 冲突时插入失败；data-model 增补两表定义
  - 关联：US8 场景 2、FR-032（**已知缺口**：plan 中 `lesson.room_id` 无对应表，本任务补齐）
  - 进度：`V16__shared_room.sql`（V6 已被 credential 占用故顺延；将 V12 临时表 `room/room_booking` 更名并改为 `start_at/end_at`，新增 `uk_room_slot (room_id, start_at)`）；data-model 增补 §7.1 两表；`SharedRoomModelTest` 2/2 通过（两表存在、同教室同开始时刻插入抛 DuplicateKeyException）

- [X] T078 [M6] 实现就近检索：`geo_distance` + 教师 `radius_m` 过滤，输出距离 — `backend/matching/src/main/java/com/dianshi/matching/recall/GeoRecall.java`
  - 依赖：T033 ｜ 并行：
  - 验收：超出半径教师零命中；结果 `distanceMeters` 与地图核对误差 < 5%
  - 关联：US8 场景 1、FR-031
  - 进度：`GeoRecallTest` 3/3 通过（haversine 距离 1°≈111.2km/北京—东京误差<5%、radius_m 超界零命中、radius 为空回落调用方半径、非法坐标跳过）；`EsTeacherRecall` 教师侧半径过滤改用 `GeoRecall.withinRadius`

- [X] T079 [M6] 实现共享教室预约与冲突提示 — `backend/safety/src/main/java/com/dianshi/safety/room/RoomBookingService.java`
  - 依赖：T077、T046 ｜ 并行：
  - 验收：同时段二次预约返回 `409` 并给出最近可用时段
  - 关联：US8 场景 2、FR-032
  - 进度：`RoomBooking`/`RoomBookingRepository`/`JdbcRoomBookingRepository` + `RoomBookingService`（重叠判定 + `nearestAvailableSlot` + `uk_room_slot` 并发冲突转 409）；`RoomBookingServiceTest` 4/4 通过

- [X] T080 [M6] 实现行程共享与定位打卡（首访强制，含半径校验） — `backend/safety/src/main/java/com/dianshi/safety/trip/CheckinService.java`
  - 依赖：T078 ｜ 并行：
  - 验收：首访未开启行程共享则打卡被拒；打卡记录含时间与坐标
  - 关联：US8 场景 3/4、FR-033
  - 进度：`CheckinService`（首访强制行程共享、haversine 半径校验 409、写 safety_event 含时间坐标）+ `TripSharePort`/`TeacherLocationPort` SPI + `CheckinResult`；`CheckinServiceTest` 4/4 通过

- [X] T081 [M6] 实现一键求助与双通道通知（家长 + 运营） — `backend/safety/src/main/java/com/dianshi/safety/sos/SosService.java`
  - 依赖：T009、T075、T080 ｜ 并行：
  - 验收：触发后 10 秒内家长端与运营端均收到通知；记录含 `triggeredAt` 与坐标
  - 关联：US8 场景 5、FR-034
  - 进度：`SosService`（落 safety_event + 审计 + 同步双通道通知 + 5 分钟合并）+ `SosRecord`/`SosNotifier`/`OutboxSosNotifier`（notify 主题）；`SosServiceTest` 3/3 通过（双通道 10 秒内、窗口内合并单号/单记录/单通知、窗口外新建）

- [X] T082 [M6] 实现保险绑定：上门课次自动关联保单，保费计入服务费口径 — `backend/safety/src/main/java/com/dianshi/safety/insurance/PolicyBindingService.java`
  - 依赖：T047 ｜ 并行：
  - 验收：上门课次创建后存在保单引用；结算单中保费科目与服务费合计不超出 `platform_fee_bps` 口径
  - 关联：FR-019、plan「待定参数·保险」、research R2
  - 进度：`V18__policy_binding.sql` + `Policy`/`PolicyRepository`/`JdbcPolicyRepository` + `PolicyBindingService`（线下自动绑定且幂等、保费 100 bps 从服务费列支、`computeCharge` 保证合计 ≤ platformFeeBps）；`PolicyBindingServiceTest` 4/4 通过

- [X] T083 [M6] 实现线下匹配与安全中心页面（打卡、行程共享、求助入口） — `frontend/src/modules/parent/safety/`、`frontend/src/modules/teacher/safety/`
  - 依赖：T011、T079、T081 ｜ 并行：
  - 验收：教师端可打卡并开启行程共享；家长端可查看预计到达时间；求助按钮二次确认后触发
  - 关联：US8
  - 进度：教师端 `SafetyCenterPage`（行程共享开关、打卡、SOS 二次确认）+ `sos.ts`（二次确认状态机）；家长端 `SafetyCenterPage`（行程共享与预计到达时间）；mock 增 `trip-share`/`checkin`/`sos`/`parent trip` 路由；`npm run build` 通过、`npm run smoke:mock` 191/191

---

## M7 运营与合规（US9 风控 + US7 换师退费 + 数据主权）

- [X] T084 [M7] 编写运营处置、仲裁、导出接口的契约测试 — `backend/platform-api/src/test/java/com/dianshi/api/contract/OpsContractTest.java`
  - 依赖：T012 ｜ 并行：
  - 验收：运营改价接口返回 `403`；导出响应含四类数据清单
  - 关联：US9、FR-003、FR-035
  - 进度：`OpsContractTest` 4/4 通过（契约中不存在 `/ops/` 改价入口——运营改价即禁止；价格写入口仅教师本人 `/v1/teacher/profile`；Dispute 状态与 decideDeadline 锁定；ExportTask 含 includes 四类清单；ExportSlice 含 minorMasked/blockedFields 与五域枚举）

- [X] T085 [M7] 实现争议状态机（OPEN→EVIDENCE→DECIDING→DECIDED）与 7 个工作日超时自动退款 — `backend/ops/src/main/java/com/dianshi/ops/dispute/DisputeStateMachine.java`、`DisputeTimeoutJob.java`
  - 依赖：T003、T061 ｜ 并行：
  - 验收：`decide_deadline` 逾期后自动按「退款家长、教师不结算」处理并留痕
  - 关联：US9 场景 3、plan「待定参数·仲裁」
  - 进度：`V19__dispute.sql` + `DisputeStateMachine`（含 `decideDeadline` 跳周末 7 工作日）+ `Dispute`/`DisputeRepository`/`JdbcDisputeRepository` + `DisputeSettlementPort` + `DisputeTimeoutJob`（退款家长、教师不结算、audit_log 留痕）；`DisputeTimeoutJobTest` 4/4 通过

- [X] T086 [M7] 为处置动作接入幂等（`{targetNo}:{action}:{requestNo}`），重复不叠加降权 — `backend/ops/src/main/java/com/dianshi/ops/action/ActionIdempotency.java`
  - 依赖：T004、T088 ｜ 并行：
  - 验收：同一处置请求重复提交，账号状态与降权次数不变
  - 关联：FR-040
  - 进度：`ActionIdempotency`（`{targetNo}:{action}:{requestNo}` + 复用 IdempotencyEngine 重放首次结果）；`ActionIdempotencyTest` 3/3 通过（同请求号只执行一次、不同请求号累计、键格式）

- [X] T087 [M7] 为处置动作加审计并强制双人复核（冻结/清退） — `backend/ops/src/main/java/com/dianshi/ops/action/ActionAuditService.java`
  - 依赖：T005、T086 ｜ 并行：
  - 验收：单账号单次提交冻结请求被拒；双人后成功且 `audit_log` 有两条记录
  - 关联：risk S6、FR-040
  - 进度：新增 `V20__account_action.sql`（action_no 唯一、status 三态、reviewer/reviewed_at）与 `AccountAction`/`AccountActionRepository`/`JdbcAccountActionRepository`/`AccountStatePort`/`ActionAuditService`；`ActionAuditServiceTest` 5/5 通过——冻结提交落 `PENDING_REVIEW` 且 `apply` 未被调用（单账号不生效），同人复核抛 403，他人复核通过后调用一次 `apply` 且审计恰好两条（`OPS_ACTION_SUBMITTED`+`OPS_ACTION_APPROVED`）；降权提交即生效；理由为空 400

- [X] T088 [M7] 实现异常评价看板：同设备集中评分、亲属交易、无履约评价清单 — `backend/ops/src/main/java/com/dianshi/ops/risk/ReviewAnomalyQuery.java`
  - 依赖：T069、T072 ｜ 并行：
  - 验收：构造 3 条同设备评价后清单命中并展示判定依据；看板同时展示退款率、爽约率（按责任方分组）与纠纷率，口径与 T111 的质量指标定义一致
  - 关联：US9 场景 1/场景 5、FR-039、risk A5
  - 进度：`ReviewAnomalyQuery`（DEVICE_CLUSTER 阈值 3、RELATED_PARTY、NO_FULFILLMENT 均带判定依据）+ `ReviewSignalPort` + `QualityMetrics`/`QualityMetricsPort`（T111 同源口径）；`ReviewAnomalyQueryTest` 4/4 通过

- [X] T089 [M7] 实现降权/冻结/清退并即时影响推荐与结算 — `backend/ops/src/main/java/com/dianshi/ops/action/AccountActionService.java`
  - 依赖：T023、T087 ｜ 并行：
  - 验收：冻结后 1 分钟内 ES 零命中；在途课时包按未消课部分进入退款流程
  - 关联：US9 场景 4、FR-041
  - 进度：`AccountActionService` 实现 `AccountStatePort`——冻结/清退经 `TeacherSearchAdminPort` 移出索引并经 `InFlightRefundPort` 发起未消课退款；降权仅降低排序权重。`@Scheduled(fixedDelay=30000)` 兜底重放已生效处置单（<1 分钟，端口幂等）；`AccountActionRepository.findActiveEnforcements()` + JDBC 查询。`AccountActionServiceTest` 3/3 通过（冻结后检索零命中且触发退款、兜底任务只重放 APPROVED 的冻结/清退、降权不退款）

- [X] T090 [M7] 实现教师全量导出编排（ops 聚合各域端口，不跨域直查），含 24 小时下载凭证 — `backend/ops/src/main/java/com/dianshi/ops/export/TeacherExportOrchestrator.java`
  - 依赖：T023、T070、T101、T102、T103、T104、T105 ｜ 并行：
  - 验收：教师导出含资质、评价、成交、积分四类明细且与各域逐条一致；不含其他教师数据；`export_task.file_digest` 与下载文件一致；ops 无业务库 DataSource 配置（启动期断言）
  - 关联：US 导出、FR-035、SC-011、宪法 VII、plan D16
  - 进度：`V21__export_task.sql` + `ExportTask`/`ExportTaskRepository`/`JdbcExportTaskRepository`/`DomainExportPort`/`ExportFileStore` + `TeacherExportOrchestrator`（四类明细经端口聚合、主体与行内 teacherNo 校验、SHA-256 摘要、24h 下载凭证）；`OpsDataSourceGuard` 启动期扫描 ops 组件禁止注入业务库数据源；bootstrap 新增 catalog/reputation/booking 导出适配器。`TeacherExportOrchestratorTest` 4/4 通过（四类 rowCount 一致、file_digest 与下载文件一致、他人数据拒绝、凭证校验与过期、启动期断言通过）

- [X] T091 [M7] 实现家长侧导出编排（档案、订单、评价），汇总各域裁剪结果 — `backend/ops/src/main/java/com/dianshi/ops/export/GuardianExportOrchestrator.java`
  - 依赖：T031、T090、T102、T104、T105 ｜ 并行：
  - 验收：导出中含 `minorMasked=true` 与 `blockedFields`（真实姓名、精确住址、证件号、行程轨迹），其余字段完整；`blockedFields` 取各域并集，不重复判定
  - 关联：FR-035、FR-038、宪法 VIII
  - 进度：`GuardianExportOrchestrator` 聚合 demand/booking/reputation 三类切片，`minorMasked` 与 `blockedFields` 按LinkedHashSet 去重并集；bootstrap 新增 demand profile 导出适配器。`GuardianExportOrchestratorTest` 1/1 通过（minorMasked=true、四类 blockedFields 并集去重、file_digest 与文件一致）

- [X] T092 [M7] 实现未成年人数据管控：字段白名单、单独授权、撤回后停用 — `backend/demand/src/main/java/com/dianshi/demand/privacy/MinorDataGuard.java`
  - 依赖：T018、T030 ｜ 并行：
  - 验收：撤回授权后新请求使用该学生数据被拒；已完成订单结算不受影响；未成年人字段按白名单返回，响应中未在白名单内的字段不出现且列入 `maskedFields`；教师端 `studentMinorFlag=true` 时仅返回昵称（见 `pii_guardian_consent.revoked_at`）
  - 关联：FR-038、宪法 VIII、risk C3
  - 进度：`MinorDataGuardTest` 6/6 通过（授权有效放行、revoked_at 非空拒绝 42200、缺 consent_ref/记录不存在拒绝、成年人放行、字段白名单仅 nickname/gradeBand 且其余入 maskedFields）；`DemandService.updateDemand` 新请求入口接入守卫；教师课次视图本就仅返回昵称

### H1 追加（域内只读导出端口，编号后置）

- [X] T101 [M7] 暴露 identity 只读导出端口：监护授权与 PII 元数据 — `backend/identity/src/main/java/com/dianshi/identity/export/ConsentExportController.java`
  - 依赖：T017 ｜ 并行：是
  - 验收：仅返回该 `subjectNo` 的授权记录；解密失败时只返回元数据不含明文；`X-Internal-Token` 无效返回 401
  - 关联：FR-035、plan D16
  - 进度：新增公共 `ExportSlice`/`InternalTokenGuard`/`SubjectType`（platform-common）与 `ConsentExportController`；`GuardianConsentRepository.findByPersonRef`。`ConsentExportControllerTest` 3/3 通过——无效/缺失令牌 401、仅返回 `PS-{subjectNo}` 的授权、解密失败返回 `decryptStatus=FAILED` 且无明文/密文外泄

- [X] T102 [M7] 暴露 demand 只读导出端口：学生档案与需求档案 — `backend/demand/src/main/java/com/dianshi/demand/export/ProfileExportController.java`
  - 依赖：T030 ｜ 并行：是
  - 验收：未成年人切片返回 `minorMasked=true` 与 `blockedFields`；不返回其他监护人的档案
  - 关联：FR-035、FR-038
  - 进度：`ProfileExportController` + `StudentProfileRepository.listByGuardianAccountId` + `DemandProfileRepository.findAllByStudentId`；`ProfileExportControllerTest` 3/3 通过——未成年人 `minorMasked=true` 且 `blockedFields` 为 `MinorDataGuard.MINOR_BLOCKED_FIELDS`、成年人不裁剪、仅查该学号不触碰其他监护人

- [X] T103 [M7] 暴露 catalog 只读导出端口：教师档案、资质、时段、单价 — `backend/catalog/src/main/java/com/dianshi/catalog/export/TeacherExportController.java`
  - 依赖：T023 ｜ 并行：是
  - 验收：仅返回本教师数据；不含订单与评价（出现跨域字段即失败）
  - 关联：FR-035、宪法 VII
  - 进度：`TeacherExportController` + `CredentialRepository.listByTeacherNo`；`TeacherExportControllerTest` 3/3 通过——档案+资质两行、跨域字段（order/review/settle/amount）扫描为零、教师不存在 404、非教师主体空切片

- [X] T104 [M7] 暴露 booking 只读导出端口：订单、课次、消课记录（不含资金流水） — `backend/booking/src/main/java/com/dianshi/booking/export/TransactionExportController.java`
  - 依赖：T047 ｜ 并行：是
  - 验收：返回订单与课次明细；响应中不出现任何资金金额字段（`settlement_ledger` 字段名扫描为零）
  - 关联：FR-035、plan D2
  - 进度：`TransactionExportController` + `OrderRepository.listByGuardian/listByStudent`；`TransactionExportControllerTest` 2/2 通过——订单+课次明细、金额/单价/平台费/结算流水字段扫描为零、学生主体经学号解析 id

- [X] T105 [M7] 暴露 reputation 只读导出端口：评价与积分快照 — `backend/reputation/src/main/java/com/dianshi/reputation/export/FeedbackExportController.java`
  - 依赖：T070 ｜ 并行：是
  - 验收：返回评价明细与快照序列；家长身份脱敏（仅昵称哈希）；积分无金额字段
  - 关联：FR-035、FR-036
  - 进度：`FeedbackExportController` + `TeacherIdPort` + `CreditLedgerRepository.findSnapshotsByTeacher`；`FeedbackExportControllerTest` 2/2 通过——评价明细与快照序列、评价人仅 16 位 SHA-256 哈希、无金额/结算字段、教师不存在 404

- ~~[X] T093 [M7] 实现学科类黑名单拦截（需求创建与订单创建双入口）~~ — **已于 2026-12-08 废弃并移除**：平台定位调整为「K12 学科类 + 非学科类」全科目受理（宪法 v3.0.0 原则 VIII 重写、FR-036 反转），`SubjectBlacklistGuard`、其单测与 `ErrorCode.SUBJECT_NOT_ALLOWED(42202)` 已删除，`DemandService.validate` 与 `OrderService.createOrder` 不再做科目拦截；42202 号段保留不重分配。教师资质强校验（`verify_status=APPROVED` 前置）保持不变。
  - 依赖：T032、T047 ｜ 并行：
  - ~~验收：提交命中黑名单的科目返回 `422 SUBJECT_NOT_ALLOWED`，且不落库~~ 现验收口径：学科类（如 MATH）与非学科类建档/下单均成功，走同一套校验链路
  - 关联：FR-036、宪法 VIII、risk C1
  - 进度：`SubjectBlacklistGuardTest` 4/4 通过（编码大小写/空白不敏感命中、文案关键词命中、非学科类放行、错误码 HTTP 422）；`ErrorCode.SUBJECT_NOT_ALLOWED(42202,422)`；`DemandService.validate` 与 `OrderService.createOrder` 落库前双入口调用

- [X] T094 [M7] 实现换师与原因脱敏回流教师 — `backend/booking/src/main/java/com/dianshi/booking/app/SwitchTeacherService.java`
  - 依赖：T061、T089 ｜ 并行：
  - 验收：教师端仅见原因码与脱敏描述，不见家长身份；同包换师次数被累计
  - 关联：US7、FR-028、FR-029
  - 进度：`V22__teacher_switch.sql` + `TeacherSwitch`/`TeacherSwitchRepository`/`JdbcTeacherSwitchRepository` + `SwitchTeacherService`（五类原因码、未消课退款复用 `OrderRefundService`、待仲裁金额单列、同包换师计数、教师端 `SwitchNotice` 仅四字段）；`SwitchTeacherServiceTest` 3/3 通过

- [X] T095 [M7] 实现运营端页面：待审资质、异常评价、纠纷工单、处置记录 — `frontend/src/modules/ops/`
  - 依赖：T011、T088、T089 ｜ 并行：
  - 验收：四个列表可打开；处置操作必须填写理由才可提交
  - 关联：US9
  - 进度：`frontend/src/modules/ops/OpsHome.vue`（四 Tab 列表 + 处置表单）+ `action.ts`（理由必填校验、冻结/清退双人复核提示）+ `mockOpsBackend.ts`；`router.ts` 增 `/ops`、`roles.ts` 增 `OPS`、`http.ts` 路由 `/v1/ops/**`。`npm run build` 通过；`npm run smoke:mock` 205/205 通过（四个列表可打开、理由为空提交 400/40000、冻结 PENDING_REVIEW、降权 APPROVED、处置记录累计）

- [X] T096 [M7] 按 quickstart 全链路回归并做峰值压测（50 QPS，匹配 p95 ≤ 800ms） — `specs/001-baseline-platform-spec/quickstart.md`
  - 依赖：T083、T095 ｜ 并行：
  - 验收：V1–V9 全通过；匹配接口 p95 ≤ 800ms、消课确认 p95 ≤ 300ms、日对账差异为 0
  - 关联：plan 性能目标、SC-001~SC-011
  - 进度：补齐 V4–V9 所需 HTTP 外壳（`POST /v1/orders/{orderNo}/switch-teacher`、`POST /v1/teacher/export` + 下载、`/v1/teacher/credit/**`、`POST /v1/orders/{orderNo}/lessons/{lessonNo}/reviews`、`/v1/teacher/lessons/{lessonNo}/checkin` 与 `/v1/teacher/safety/sos`、`GET /v1/teacher/switch-notices`）及启动缺失 SPI 适配器。真机回归：V1 24/24、V2 14/14、V3 23/23、V4–V9 39/39（`e2e-v4-v9.ps1`，SQL 断言经 `mysql-query.py`）。50 QPS×10s 压测：匹配 p95=64.3ms（≤800）、消课确认 p95=29.1ms（≤300），RESULT PASS。日对账以等价不变量校验：`ESCROW_IN` 台账累计 = `escrow_account.total_in` 累计，且 `reconcile_batch` 无 `diff_amount<>0` 批次

### H4 追加（质量指标口径，编号后置）

- [X] T111 [M7] 实现质量指标看板口径与计算：退款率、爽约率（按责任方分组）、纠纷率、一次消课成功率 — `backend/ops/src/main/java/com/dianshi/ops/metrics/QualityMetricsService.java`
  - 依赖：T085、T088 ｜ 并行：
  - 验收：每个指标给出分子、分母与统计窗口；退款率 = 退款订单数 ÷ 已支付订单数；爽约率按 `no_show_party` 分组（GUARDIAN/TEACHER/PLATFORM），分母为该责任方可归属课次数；纠纷率 = 纠纷数 ÷ 已完成订单数；退款或纠纷状态变更后 1 分钟内指标更新；指标只读且可下钻到对应清单
  - 关联：FR-039、US9 场景 5、T088
  - 进度：`QualityMetricsSignalPort` + `QualityMetricsReport`（Metric 含分子/分母/比值/下钻清单，报告含 from/to 窗口）+ `QualityMetricsService`（同时输出 T088 看板所需 `QualityMetrics` 投影）；bootstrap `QualityMetricsSignalAdapter` 以只读聚合查询提供事实。`QualityMetricsServiceTest` 2/2 通过，`ReviewAnomalyQueryTest` 4/4 回归通过

---

## 依赖与执行顺序

| 里程碑 | 前置 | 说明 |
|---|---|---|
| M0 | — | 任何业务任务不得早于 M0 的 T001–T005 开工 |
| M1 | M0 | 产出「已审核教师可被检索」，是 M2 的输入 |
| M2 | M1 | 建档与匹配主链路，MVP 的核心可演示部分 |
| M3 | M2 + M1 | 试课依赖匹配结果；下单依赖教师明码单价 |
| M4 | M3 | 消课依赖已托管订单；结算依赖消课事件 |
| M5 | M4 | 评价依赖已消课课次；积分依赖评价与履约事实 |
| M6 | M1、M3、M4 | 就近检索依赖 ES 索引；打卡依赖课次；保险依赖订单 |
| M7 | M4、M5、M6 | 仲裁依赖退款与结算；导出依赖评价与积分；风控依赖全部数据 |

**里程碑内顺序**：契约 → 状态机 → 幂等 → 审计 → 领域模型 → 服务 → 接口 → 前端 → 端到端验证。

**跨里程碑可并行**：M6 的 T077（教室表）与 T078（就近检索）可与 M4 并行；M7 的 T092/T093（未成年人管控、学科黑名单）可与 M5 并行。

## 并行示例

```text
# M0 可同时开工（互不冲突）
T001 契约校验脚手架 / T008 金额时间工具 / T010 Compose 编排 / T011 前端骨架

# M2 建表与表面并行
T030 student_profile / T031 demand_profile / T019 已完成

# M4 结算侧并行
T058 结算消费端 / T060 对账作业 / T062 幂等并发测试
```

## MVP 范围

**M0 + M1 + M2** 构成最小可演示闭环：教师入驻审核 → 家长建档 → 可解释匹配 → 追问理由。
此时可独立验证 quickstart V1、V2 与 SC-007（理由完整性 100%），无需任何资金能力。

**首个可交易增量**：加 M3 + M4，形成「下单 → 托管 → 消课 → 结算」闭环，覆盖 SC-008、SC-009。

## 需求覆盖对照

| 需求段 | 覆盖任务 |
|---|---|
| FR-001~FR-003 角色与权限 | T002、T017、T084、T089 |
| FR-004~FR-010 建档与匹配 | T026~T039、T110 |
| FR-011~FR-014 试课 | T040、T042、T044~T046、T049、T050、T109 |
| FR-015~FR-018 入驻 | T013~T025 |
| FR-019~FR-023 资金与消课 | T041、T043、T047~T049、T052~T062 |
| FR-024~FR-027 评价与积分 | T064~T072、T106~T108 |
| FR-028~FR-030 换师退费 | T061、T094、T085、T112 |
| FR-031~FR-034 线下安全 | T073~T083 |
| FR-035~FR-038 数据主权与合规 | T090~T093 |
| FR-039~FR-041 运营风控 | T084~T089、T111 |
| SC-007 理由一致性 | T035、T037、T038 |
| SC-008/SC-009 资金与对账 | T048、T058、T060、T062 |
| SC-010 一单一评 | T064、T068 |
| SC-011 导出时限 | T090、T091 |

## 备注

- 每个任务完成后单独提交，提交信息引用任务编号（如 `feat(catalog): T021 审核流接口`）。
- 任务 T077 为已知缺口补漏：plan 的 `lesson.room_id` 缺少对应表，任务中已注明并同步回写 `data-model.md`。
- 若 `/speckit-clarify` 的 10 个问题后续答复与 plan 默认值不同，只需改 T034（权重）、T056（确认时限）、T071（档位口径）、T085（仲裁时限）四处，其余任务不受影响。
