# Quickstart: 点师平台基线端到端验证

**Feature**: `001-baseline-platform-spec` | **Date**: 2026-11-27

配套文档：[data-model.md](./data-model.md) · [contracts/parent-api.yaml](./contracts/parent-api.yaml) ·
[contracts/teacher-api.yaml](./contracts/teacher-api.yaml) · [risks.md](./risks.md)

---

## 1. 前置条件

| 依赖 | 版本 | 说明 |
|---|---|---|
| JDK | 17 | `java -version` 校验 |
| Maven | 3.9+ | 或使用仓库自带 wrapper |
| Node.js | 20+ | 前端构建 |
| Docker + Compose | 24+ | 中间件编排 |
| 本机内存 | ≥ 16GB | ES + MySQL + RocketMQ 同时运行 |

## 2. 启动中间件

```bash
cd backend/deploy
docker compose up -d              # mysql / redis / elasticsearch / rocketmq-namesrv / rocketmq-broker
docker compose ps                 # 五个容器均为 healthy 后继续
```

预期：MySQL 完成三库初始化（`ds_domain`、`ds_settlement`、`ds_pii`），
ES 索引模板创建成功，RocketMQ 三主题（`lesson-confirmed`、`settlement`、`notify`）可查询。

## 3. 启动后端

```bash
cd backend
mvn -q clean install -DskipTests
mvn -q -pl platform-bootstrap spring-boot:run -Dspring-boot.run.profiles=local
```

健康检查：

```bash
curl -s http://localhost:8080/actuator/health
```

预期：`{"status":"UP"}`，且 `/actuator/health` 中 `db`、`redis`、`es`、`rocketmq` 均为 UP。

## 4. 启动前端

```bash
cd frontend
npm ci
npm run dev          # 默认 5173
```

预期：家长端入口 `/parent`、教师端入口 `/teacher` 均可打开，未登录自动跳转登录。

## 5. 端到端验证场景

### V1 建档 → 匹配 → 追问理由

1. 家长登录，创建学生档案与需求档案（`POST /v1/demands`）；学段为 `PRIMARY/JUNIOR` 时必须带 `guardianConsent`。
2. 发起匹配（`POST /v1/matches`）。
3. 对首位候选追问（`POST /v1/matches/{matchNo}/teachers/{teacherNo}/explain`）。

**通过标准**：
- 返回 3–5 位候选，每位 `reasons` 含 `SUBJECT`、`TIME`、`LOCATION`、`STYLE`、`SIMILAR_EFFECT`、`CREDIT` 六项特征。
- 同一需求重复匹配（供给不变）结果与顺序一致。
- 追问返回的 `reasons` 与首次展示逐项一致（可对比 `weightBps` 与 `contribution`）。
- `Σ contribution = totalScore`。
- 未成年人建档缺 `guardianConsent` 返回 `422 MINOR_CONSENT_REQUIRED`；成功后响应带 `minorFlag=true`、`consentStatus=GRANTED` 与 `consentRef`。

### V2 教师入驻审核前置

1. 新教师提交入驻（`POST /v1/teacher/applications`）。
2. 家长发起匹配，检索该教师。

**通过标准**：审核中教师不出现在任何匹配结果中；审核通过后可出现；资质置过期后可被匹配到前即消失。

### V3 试课 → 三方评价 → 全额退款

1. 预约试课（`POST /v1/trials`）。
2. 家长、学生、教师分别评价（`POST /v1/trials/{trialNo}/reviews`）。
3. 申请全额退款（`POST /v1/trials/{trialNo}/refund`）。

**通过标准**：三方评价各自独立可查；退款无需上传材料即受理；同一师生二次试课不再享受低价（返回 409）。

### V4 下单 → 托管 → 消课确认 → 结算

1. 购买课时包（`POST /v1/orders`），确认 `platformFeeBps ∈ [800,1200]`。
2. 模拟托管方回调入账：按 [internal-escrow-api.yaml](./contracts/internal-escrow-api.yaml) 调
   `POST /internal/escrow/deposit-callback`（带 `X-Escrow-Signature`，`eventType=DEPOSIT`、`status=SUCCESS`）。
3. 教师完课（`POST /v1/teacher/lessons/{lessonNo}/finish`）。
4. 家长确认消课（`POST /v1/orders/{orderNo}/lessons/{lessonNo}/confirm`）。
5. 查询教师收入（`GET /v1/teacher/earnings`）。

**通过标准**：
- `settlement_ledger` 中该 `lesson_no` 仅一条 `LESSON_SETTLE`，金额 = `unit_price − round(unit_price × fee_bps / 10000)`。
- 重复提交同一确认请求（相同 `Idempotency-Key`）不产生第二条流水。
- 平台侧可支配课时费余额为 0；日对账 `diff_amount = 0`。
- `lesson.status` 经 `SettlementCompleted` 事件变为 `SETTLED`；停掉 booking 消费者重跑，状态不变而流水仍生成，恢复消费后补齐。

### V5 未确认超时转仲裁

1. 教师完课，家长在确认期内不操作（本地可将确认时限配置为 1 分钟用于测试）。
2. 触发超时扫描。

**通过标准**：课次转 `PENDING_ARBITRATION`，既不结算也不退款；运营侧出现待处理事项。

### V6 评价与积分

1. 消课后家长与学生分别评价（`POST /v1/orders/{orderNo}/lessons/{lessonNo}/reviews`）。
2. 查询教师档案（`GET /v1/teacher/profile`）。
3. 兑换曝光配额（`POST /v1/teacher/credit/redemptions`，`itemType=EXPOSURE_QUOTA`）。
4. 用 `itemType=CASH` 再试一次。

**通过标准**：同一课次同一角色重复评价返回 409；积分与档位变化可查；已成交订单价格不变；
兑换成功后 `remainingPoints` 减少且 `credit_redemption` 无金额字段；`itemType=CASH` 返回 422 且不扣分；
同类权益生效期内重复兑换返回 409。

### V7 换师与退费

1. 申请换师（`POST /v1/orders/{orderNo}/switch-teacher`）。
2. 申请退费（`POST /v1/orders/{orderNo}/refunds`）。

**通过标准**：可退金额 = 未消课部分；待仲裁金额单独列示且不退还；教师端可见脱敏原因。

### V8 教师全量导出

1. 教师发起导出（`POST /v1/teacher/export`）。
2. 轮询任务并下载。

**通过标准**：24 小时内完成；包含资质、评价、成交、积分四类明细；逐条与库内记录一致；
导出文件不含其他教师的任何数据。

### V9 一键求助

1. 上课中点触发（`POST /v1/teacher/safety/sos`）。

**通过标准**：家长端与运营端同时收到；记录触发时间与坐标；已生成的求助记录不可删除。

## 6. 自动化验证

```bash
# 后端单元 + 集成（Testcontainers，含模块边界断言）
cd backend && mvn -q verify

# 契约校验：请求/响应必须匹配 OpenAPI
cd backend && mvn -q -pl platform-api test -Dtest='*ContractTest'

# 契约破坏性变更检测
npx oasdiff breaking specs/001-baseline-platform-spec/contracts/parent-api.yaml <baseline.yaml>

# 前端
cd frontend && npm run test:unit
```

**通过标准**：模块边界测试 0 失败（尤其 `matching` 不得依赖 `settlement`）；
契约测试 0 失败；无破坏性契约变更（或已升级版本号）。

## 7. 常见问题

| 现象 | 排查 |
|---|---|
| 匹配返回 0 候选 | 检查 ES 是否完成教师索引同步（`verify_status=APPROVED` 才会入库） |
| 结算未生成 | 检查 RocketMQ 消费组是否启动、`outbox_message` 是否有 PENDING 堆积 |
| 对账 `DIFF` | 查看 `reconcile_batch.detail`，核对托管方流水号与本地 `external_txn_no` |
| 日志出现明文手机号 | 说明脱敏组件未覆盖该路径，属 S1 风险，需立即修复 |
