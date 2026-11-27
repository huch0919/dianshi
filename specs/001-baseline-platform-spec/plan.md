# Implementation Plan: 点师平台基线（师生直连撮合）

**Branch**: `001-baseline-platform-spec` | **Date**: 2026-11-27 | **Spec**: [spec.md](./spec.md)

**Input**: Feature specification from `specs/001-baseline-platform-spec/spec.md`

## Summary

以 Spring Boot 3.x 多模块单体（modulith）落地 9 个限界上下文，资金与履约走显式状态机，
匹配采用可解释规则加权，积分走事件溯源 + 快照回放。本期交付家长端与教师端主链路：
建档 → 匹配（含理由）→ 试课 → 课时包下单 → 托管 → 消课确认 → 结算 → 双评积分 → 换师退费，
并配套运营风控与线下安全能力。前端 Vue 3 + TypeScript 单应用双角色入口。

## Technical Context

**Language/Version**: Java 17（后端）、TypeScript 5.x（前端）

**Primary Dependencies**: Spring Boot 3.x（Web、Validation、Data JPA、Actuator）、
MySQL Connector/J、Lettuce（Redis）、Elasticsearch Java Client、RocketMQ Spring Boot Starter、
Flyway、MapStruct、Spring Security + JWT、springdoc-openapi；
前端 Vue 3 + Vite + Pinia + Vue Router + Axios + openapi-typescript 生成类型

**Storage**: MySQL 8（业务库 `ds_domain`、资金库 `ds_settlement`、PII 库 `ds_pii` 三库分离，
金额统一 `BIGINT` 存「分」，费率存「基点 bps」）；Redis（会话、限流、匹配结果缓存）；
Elasticsearch（教师检索与 geo 距离查询）

**Testing**: JUnit 5 + Testcontainers（MySQL/Redis/Elasticsearch/RocketMQ）、
ArchUnit（模块边界与依赖方向断言）、契约测试（OpenAPI 请求/响应校验）、前端 Vitest

**Target Platform**: Linux 容器；Docker Compose 单机可跑，预留 K8s（Helm 目录占位）

**Project Type**: Web 应用（backend 多模块 + frontend 单应用）

**Performance Goals**: 匹配接口 p95 ≤ 800ms（含检索与打分）；下单/消课确认 p95 ≤ 300ms；
教师检索 p95 ≤ 150ms；异步结算消息端到端 ≤ 5s

**Constraints**: 金额禁止浮点；所有状态迁移幂等（幂等键 = 订单号 + 动作）；
结算模块独占资金表；PII 与业务数据物理隔离；未成年人数据禁止进入导出例外；
单机 Compose 需在 8C16G 内跑通全链路

**Scale/Scope**: 首期目标 1 万注册家长、2 千教师、日均 500 单、峰值 50 QPS；
11 张核心表、4 份 OpenAPI（含内部托管回调与域内导出）、双端共 28 个页面

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| 原则 | 计划中的落实方式 | 结论 |
|---|---|---|
| I 平台定位边界 | 无排课/雇佣/提分承诺模块；`matching` 只做撮合；不做考勤与作业 | PASS |
| II 资金红线 | `settlement` 独占 `ds_settlement`；课时费只入托管账户；`platform_fee_bps ∈ [800,1200]`；结算仅由消课确认事件触发；日对账任务 | PASS |
| III 排序不可售卖 | `matching` 打分入参只有档案特征与信用分；表结构无竞价/广告字段；ArchUnit 禁止 matching 依赖结算与投放 | PASS |
| IV 可解释推荐 | `match_result` 存 `feature_code/weight/contribution`；接口必返 `reasons[]`；`Σcontribution` 与总分一致性单测 | PASS |
| V 评价真实性 | `review.order_id` 唯一约束；评价权重由设备/关系链/履约规则计算并落 `weight_bps` | PASS |
| VI 积分不可变现 | `credit_event` 事件类型枚举白名单；无提现/转让端点；积分不参与任何金额计算（ArchUnit + 代码评审） | PASS |
| VII 教师数据主权 | `catalog` 提供全量导出任务，输出压缩包，含评价原文（脱敏家长身份） | PASS |
| VIII 合规边界 | `catalog` 学科类目黑名单拦截；`teacher.verify_status` 为推荐前置；PII 库未成年人标记 + 导出口径开关 | PASS |

**Gate 结果**：无违反项，无需 Complexity Tracking 例外记录。

## 待定参数（plan 已取默认值，可在 tasks 前调整）

| 参数 | 默认值 | 影响 |
|---|---|---|
| 消课确认时限 | 48 小时，超时进入待仲裁（不自动结算） | 订单状态机、定时任务、仲裁入口 |
| 退款到账 | 3 个工作日原路退回 | 退款状态机、对账口径 |
| 匹配权重 | 学科 30 / 时间 20 / 位置 15 / 风格 10 / 相似学员效果 10 / 信用积分 15（合计 100） | 打分器常量、理由贡献度 |
| 冷启动降级 | 无历史数据项记 0.5 中性分并标注「数据不足」 | 打分器分支、理由文案 |
| 评分主体权重 | 家长 60% / 学生 40%；学生 <12 岁可缺失，代评需标注 | 积分输入聚合 |
| 阶梯口径 | 按自然月已消课有效课时定档，次月生效，不回溯 | 费率档位计算 |
| 仲裁 | 双方均可发起、发起方举证、7 个工作日裁定，超时默认退款 | 仲裁状态机 |
| 保险 | 平台统一投保，保费含在服务费内 | 成本口径、结算单科目 |

> 上述参数对应 `/speckit-clarify` 未答复的 10 个问题。若后续答复不同，仅需修改
> `matching` 权重配置、`booking` 时限常量与 `settlement` 费率档位表，不影响模块划分。

## Project Structure

### Documentation (this feature)

```text
specs/001-baseline-platform-spec/
├── plan.md              # 本文件
├── research.md          # Phase 0：托管/共享教室/资质核验调研
├── data-model.md        # Phase 1：11 张核心表 + 索引 + 状态机
├── quickstart.md        # Phase 1：端到端验证指南
├── risks.md             # 风险清单（合规/资金/安全/冷启动）
├── contracts/
│   ├── parent-api.yaml  # 家长端 OpenAPI 3.1
│   └── teacher-api.yaml # 教师端 OpenAPI 3.1
└── tasks.md             # Phase 2（/speckit-tasks 生成）
```

### Source Code (repository root)

```text
backend/
├── pom.xml                          # 父 POM（dependencyManagement、模块聚合）
├── platform-bootstrap/              # Spring Boot 启动、三数据源装配、Flyway、Actuator
├── platform-common/                 # 共享内核：错误码、Result、幂等组件、金额/费率值对象、加解密
├── platform-api/                    # HTTP 层：家长端/教师端 Controller、鉴权过滤器、OpenAPI 装配
├── identity/                        # 账户、角色、认证、授权、PII 引用
├── catalog/                         # 教师档案、资质核验、时段、单价、ES 索引同步
├── demand/                          # 家长档案、学生档案、档案版本
├── matching/                        # 召回（ES）+ 规则打分 + 理由生成 + 结果快照
├── booking/                         # 试课、课时包订单、课次、消课确认、换师
├── settlement/                      # 托管账户、结算、退款、对账（独占资金库）
├── reputation/                      # 评价、防刷权重、积分事件溯源与快照
├── safety/                          # 行程共享、定位打卡、一键求助、保险记录
├── ops/                             # 风控清单、仲裁、处置与审计
└── deploy/
    ├── docker-compose.yml
    ├── mysql/init/                  # 三库与账号初始化脚本
    └── k8s/                         # 预留 Helm chart 占位

frontend/
├── package.json
├── vite.config.ts
├── src/
│   ├── app/                         # 应用装配、路由守卫、角色分流
│   ├── shared/                      # 组件库、请求封装、类型（由 OpenAPI 生成）
│   ├── modules/
│   │   ├── parent/                  # 建档、匹配、试课、订单、评价、换师
│   │   └── teacher/                 # 入驻、档期、课表、收入、导出
│   └── styles/
└── tests/                           # Vitest 组件与流程测试

docs/
└── adr/                             # 关键技术决策记录（与 plan 决策一一对应）
```

**Structure Decision**: 采用「多模块单体 + 三库物理分离」。`settlement` 虽在同一构建内，
但使用独立 DataSource 与独立 schema，仓储类包级私有，仅通过 `SettlementPort` 暴露结算/退款/对账三个用例；
`platform-api` 聚合各上下文用例，禁止反向依赖。ArchUnit 规则固化于 `platform-common` 测试中。

## 模块边界与依赖方向

```text
platform-api ──► identity / demand / catalog / matching / booking / reputation / safety / ops
                                            │
                                            └──► settlement（仅经 SettlementPort + 领域事件）

所有领域模块 ──► platform-common（仅共享内核，不含业务实体）
settlement ──► 只发布事件（SettlementCompleted / RefundCompleted / RefundFailed），由 booking 消费后自行推进
              order/lesson 状态；settlement 既不依赖也不写入业务模块，业务状态字段不进入 ds_settlement
ops ──► 各上下文的只读导出端口（HTTP 内部契约），负责跨域聚合与打包；不得直连业务库
禁止：matching ──► settlement / ops；demand ──► settlement；任何模块 ──► settlement 仓储；
      settlement ──► 任何业务模块仓储；catalog / demand / reputation / identity 跨上下文读他域表做导出（ArchUnit 断言）
```

**状态归属（C2 决策）**：`order.status`、`lesson.status` 的唯一写入方是 `booking`。settlement 只记录资金事实
（`escrow_account`、`settlement_ledger`、`refund_record`），通过 outbox 发布结果事件；booking 侧监听器做幂等消费，
只允许向前推进（重复事件与乱序事件均不改变已到达的更后状态）。日对账作业作为最终兜底，发现状态与资金不一致时告警
并重放事件，绝不由 settlement 直接改业务表。

| 上下文 | 对外暴露 | 依赖 | 禁止 |
|---|---|---|---|
| identity | 鉴权、角色、PII 存取、**同意记录导出端口** | common | 依赖任何业务模块 |
| demand | 档案 CRUD、版本查询、**家长数据导出端口** | common、identity | 直接访问资金表；读 booking/reputation 表 |
| catalog | 教师档案、资质、时段、**教师数据导出端口** | common、identity、ES | 直接改写订单；读 booking/reputation 表 |
| matching | 匹配、追问理由 | common、demand、catalog（只读） | 依赖 settlement、ops |
| booking | 试课、订单、课次、消课、**订单/课次状态** | common、demand、catalog、settlement(port)、settlement 事件（只读） | 直接写资金表；绕过事件直接置 `SETTLED/REFUNDED` |
| settlement | 托管、结算、退款、对账 | common、identity(只读) | 依赖业务模块；写 order/lesson 状态 |
| reputation | 评价、积分事件、快照、**评价/积分导出端口** | common、booking(只读事件) | 影响已成交价格；读其他域表 |
| safety | 行程、打卡、求助 | common、booking(只读) | 访问资金 |
| ops | 风控、仲裁、处置、**导出编排与打包** | common、全部(只读端口 + 处置命令) | 改价、改默认排序、直连业务库 |

## 关键技术决策

| # | 决策 | 放弃的方案 | 原因 |
|---|---|---|---|
| D1 | 多模块单体（Maven modules），按上下文分包，预留按模块拆服务 | 一开始就拆微服务 | 首期 50 QPS，微服务的注册中心/链路追踪/分布式事务成本远高于收益；模块化包结构已保证后续可拆 |
| D2 | `settlement` 独立 DataSource + 独立 schema，仅经 `SettlementPort` 与领域事件交互 | 共用单库、按表名约定隔离资金表 | 级联查询会让其他模块自然获得资金表读权限，红线无法在结构上强制 |
| D3 | 本地消息表 + RocketMQ 事务消息保证「消课确认 → 结算」最终一致 | Seata AT 模式分布式事务 | 资金只允许单向可重放的异步推进，Seata 回滚语义对资金不友好，且组件引入过重 |
| D4 | 幂等键 `(order_no, action)` 落唯一索引，前置 Redis SETNX 去重 | 仅 Redis 去重 / 仅数据库唯一约束 | 仅 Redis 存在丢键后重复扣款风险；仅数据库会在高并发下频繁冲突抛错，组合方案兼顾性能与正确性 |
| D5 | 显式状态机：枚举 + 允许迁移表（代码内声明），禁用 Spring StateMachine | Spring StateMachine 框架 | 框架状态持久化与调试成本高，本项目状态少且需严格白名单校验，手写迁移表更可控可测 |
| D6 | 匹配 = ES 召回（学科/时段/geo）+ Java 规则加权打分（六特征：学科/时间/位置/风格/相似学员效果/信用积分）+ 理由生成 | 向量召回 + 学习排序模型作为主排序 | 违反原则 IV（不可解释）；冷启动无数据；规则权重可复算可审计。信用积分作为显式特征，落实原则 III 的「排序只由匹配强度与信用积分决定」 |
| D7 | 匹配结果快照落 `match_result`（含特征与贡献度），缓存 key 绑定档案版本与供给版本 | 实时重算、不落库 | 复盘与「为什么推荐他」必须可复现；不落库则无法证明未受干预 |
| D8 | 积分 = append-only `credit_event` + 周期性 `credit_snapshot`，支持按时间点回放 | 仅存当前分值 / 实时全量重算 | 仅存分值无法解释积分来源；实时全量重算随事件量增长不可控 |
| D9 | PII 独立库 + 字段级 AES-GCM 加密，业务表只存 `pii_ref`；未成年人单独标记 | 同库列级加密 / 仅脱敏展示 | 同库加密仍可被业务 SQL 联查；物理分离才能支撑导出与删除的最小作用域 |
| D10 | 三库部署于同一 MySQL 实例（Compose），但账号权限按库隔离，预留拆实例 | 一开始就多实例 | 单机演示成本；权限隔离已能表达边界，K8s 阶段可直接拆实例 |
| D11 | OpenAPI 3.1 手写为唯一契约源，CI 用 oasdiff 做破坏性变更检测，前端由契约生成类型 | 代码优先注解生成 | 注解生成会让实现悄悄改变契约；契约先行要求反向约束实现 |
| D12 | 金额全链路 `BIGINT` 分 + 费率 `bps` 整数；禁止 `double/BigDecimal` 入参 | 以元为单位 BigDecimal | 浮点误差不可接受；分与基点足够表达业务精度，且跨语言一致 |
| D13 | 单前端应用双角色路由（家长端/教师端），共享组件与类型 | 双仓库双应用 | 两端口径高度重叠（订单、评价、导出），拆开会导致契约与组件重复维护 |
| D14 | 评价权重规则化（设备重合、关系链、履约历史）落 `weight_bps`，可复算 | 人工判定 / 纯模型判定 | 原则 V 要求「必须可识别并衰减」，规则化权重可出证据、可申诉 |
| D15 | 订单/课次状态归 `booking` 独占，settlement 只发布 `SettlementCompleted`/`RefundCompleted`/`RefundFailed`，由 booking 幂等消费推进 | settlement 直接更新 `order.status`/`lesson.status` | 直接更新会让 settlement 反向依赖业务模块，破坏「资金上下文独立」；事件回写保留单向依赖，且失败可重放、可用日对账校准 |
| D16 | 全量导出由 `ops` 编排：各上下文只暴露**本域只读导出端口**，ops 聚合、脱敏、打包并生成下载凭证 | 在 catalog / demand 内跨域查询后聚合；各端自行打包 | 跨域查询会形成隐性耦合（catalog 需要 reputation 与 booking 数据），并绕过各域的字段权限；ops 本已承担「数据导出、未成年人管控」，聚合放这里职责一致，且端口可按域审计 |
| D17 | 积分兑换只写 `credit_redemption` 的权益记录（曝光配额 / 派单优先级 / 费率档位），由 matching 读配额与优先级、settlement 读档位；兑换不产生任何资金流水 | 积分折现、抵扣课时费、账号间转让；兑换直接改订单价格 | 原则 VI 要求积分不可变现；权益化兑换让「消耗」可审计（`cost_points` + 快照余额），且与资金路径彻底隔离；直接改价会破坏历史订单价格不可变 |

## Phase 0 研究结论（详见 research.md）

- 托管合作方资质与接入方式：银行存管 / 持牌支付机构备付金账户 / 信托式监管，选型与接入前置条件。
- 共享教室签约模式：场地直签、平台转租、第三方空间平台 API 合作三种模式的合规与成本差异。
- 资质线上核验渠道：教师资格证核验、学历核验、背景调查服务的可获取性与授权要求。

## Phase 1 设计产物

- [data-model.md](./data-model.md)：11 张核心表、字段、索引、状态机与幂等表设计。
- [contracts/parent-api.yaml](./contracts/parent-api.yaml)：家长端契约（匹配、试课、下单、消课、评价、退款、导出）。
- [contracts/teacher-api.yaml](./contracts/teacher-api.yaml)：教师端契约（入驻、档期、接单、课表、收入、导出）。
- [contracts/internal-escrow-api.yaml](./contracts/internal-escrow-api.yaml)：托管方回调契约（入账结果、退款结果、按流水查证），仅内网 mTLS + HMAC 签名，`escrowTxnNo` 为幂等键。
- [contracts/internal-export-api.yaml](./contracts/internal-export-api.yaml)：域内只读导出契约（identity / demand / catalog / booking / reputation 五个切片端口），供 ops 编排聚合，禁止跨域拼装。
- [quickstart.md](./quickstart.md)：Compose 起服务 + 端到端验证脚本说明。
- [risks.md](./risks.md)：合规、资金、安全、冷启动四类风险与缓解措施。

## Complexity Tracking

无宪法违反项，本节不适用。
