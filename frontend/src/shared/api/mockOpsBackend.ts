/**
 * 运营端内存 mock 后端：仅当 VITE_USE_MOCK === '1' 且路径以 /v1/ops/ 开头时由 http.ts 路由到此处。
 * 提供 T095 四个列表与处置提交（理由必填）：
 * - GET  /v1/ops/teachers/pending   待审资质
 * - GET  /v1/ops/reviews/anomalies  异常评价
 * - GET  /v1/ops/disputes           纠纷工单
 * - GET  /v1/ops/actions            处置记录
 * - POST /v1/ops/actions            提交处置（理由为空 → 400 / 40000；冻结/清退 → PENDING_REVIEW）
 */

export interface MockOpsResponse {
  status: number
  body: { code: number; message: string; traceId?: string; data?: unknown }
}

export interface MockPendingTeacher {
  applicationNo: string
  displayName: string
  gradeBand: string
  submittedAt: string
}

export interface MockAnomalyItem {
  category: 'DEVICE_CLUSTER' | 'RELATED_PARTY' | 'NO_FULFILLMENT'
  reviewNos: string[]
  basis: string
}

export interface MockDisputeItem {
  disputeNo: string
  orderNo: string
  status: 'OPEN' | 'EVIDENCE' | 'DECIDING' | 'DECIDED' | 'CLOSED'
  decideDeadline: string
}

export interface MockAccountAction {
  actionNo: string
  targetNo: string
  actionType: 'DOWNWEIGHT' | 'FREEZE' | 'REMOVE'
  status: 'PENDING_REVIEW' | 'APPROVED' | 'REJECTED'
  reason: string
  requesterId: number
}

export interface MockOpsSnapshot {
  pendingTeachers: MockPendingTeacher[]
  anomalies: MockAnomalyItem[]
  disputes: MockDisputeItem[]
  actions: MockAccountAction[]
}

const seed = (): MockOpsSnapshot => ({
  pendingTeachers: [
    {
      applicationNo: 'AP202612010001',
      displayName: '王老师',
      gradeBand: 'JUNIOR',
      submittedAt: '2026-12-01T09:00:00Z'
    },
    {
      applicationNo: 'AP202612020002',
      displayName: '李老师',
      gradeBand: 'SENIOR',
      submittedAt: '2026-12-02T10:30:00Z'
    }
  ],
  anomalies: [
    {
      category: 'DEVICE_CLUSTER',
      reviewNos: ['RV1001', 'RV1002', 'RV1003'],
      basis: '同一设备 3 条评价（device=DEV-9）'
    },
    {
      category: 'RELATED_PARTY',
      reviewNos: ['RV1004'],
      basis: '关系链互评：评价人账号 42 与教师 T20260001'
    }
  ],
  disputes: [
    {
      disputeNo: 'D202612010001',
      orderNo: 'O202612010001',
      status: 'OPEN',
      decideDeadline: '2026-12-15T00:00:00Z'
    }
  ],
  actions: [
    {
      actionNo: 'ACT202612010001',
      targetNo: 'T20260009',
      actionType: 'DOWNWEIGHT',
      status: 'APPROVED',
      reason: '评价异常集中',
      requesterId: 1001
    }
  ]
})

let state: MockOpsSnapshot = seed()
let actionSeq = 1

const ok = (data: unknown, status = 200): MockOpsResponse => ({
  status,
  body: { code: 0, message: 'OK', traceId: 'mock-ops', data }
})

const fail = (status: number, code: number, message: string): MockOpsResponse => ({
  status,
  body: { code, message, traceId: 'mock-ops' }
})

interface MockActionBody {
  targetNo?: string
  actionType?: string
  reason?: string
}

const ACTION_TYPES = new Set(['DOWNWEIGHT', 'FREEZE', 'REMOVE'])

/** 提交处置：理由与目标必填；冻结/清退进入待复核。 */
export function submitAction(body: MockActionBody): MockOpsResponse {
  if (!body.targetNo || !body.targetNo.trim()) {
    return fail(400, 40000, '缺少处置目标')
  }
  if (!body.actionType || !ACTION_TYPES.has(body.actionType)) {
    return fail(400, 40000, '处置类型不合法')
  }
  if (!body.reason || !body.reason.trim()) {
    return fail(400, 40000, '处置必须填写理由')
  }
  const dualReview = body.actionType === 'FREEZE' || body.actionType === 'REMOVE'
  const action: MockAccountAction = {
    actionNo: `ACT20261207${String(actionSeq).padStart(4, '0')}`,
    targetNo: body.targetNo.trim(),
    actionType: body.actionType as MockAccountAction['actionType'],
    status: dualReview ? 'PENDING_REVIEW' : 'APPROVED',
    reason: body.reason.trim(),
    requesterId: 1001
  }
  actionSeq += 1
  state.actions.unshift(action)
  return ok(action, 201)
}

export function handleOpsMockRequest(method: string, path: string, body?: unknown): MockOpsResponse {
  if (method === 'GET' && path === '/v1/ops/teachers/pending') {
    return ok({ items: [...state.pendingTeachers] })
  }
  if (method === 'GET' && path === '/v1/ops/reviews/anomalies') {
    return ok({ items: [...state.anomalies] })
  }
  if (method === 'GET' && path === '/v1/ops/disputes') {
    return ok({ items: [...state.disputes] })
  }
  if (method === 'GET' && path === '/v1/ops/actions') {
    return ok({ items: [...state.actions] })
  }
  if (method === 'POST' && path === '/v1/ops/actions') {
    return submitAction((body ?? {}) as MockActionBody)
  }
  return fail(404, 40400, `未找到 mock 运营接口：${method} ${path}`)
}

/** 测试用快照与重置。 */
export function mockOpsSnapshot(): MockOpsSnapshot {
  return {
    pendingTeachers: [...state.pendingTeachers],
    anomalies: [...state.anomalies],
    disputes: [...state.disputes],
    actions: [...state.actions]
  }
}

export function mockResetOps(): void {
  state = seed()
  actionSeq = 1
}
