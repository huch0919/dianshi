/**
 * 教师端内存 mock 后端：仅当 VITE_USE_MOCK === '1' 时由 http.ts 路由到此处。
 * 状态机：提交申请 → PENDING →（dev 开关）APPROVED / REJECTED(带原因) / EXPIRED。
 * 课次与收入域（/v1/teacher/lessons、/v1/teacher/earnings、完课 finish）数据存于
 * mockParentBackend 的订单/课次内存态，此处委托 handleLessonDomainRequest 处理
 * （应用内两后端为同一单例共享状态；见 mockParentBackend.ts 消课域）。
 * 纯 TypeScript、无浏览器专属 API，可在 node 中直接运行（供冒烟脚本验证）。
 */
import type { components } from './generated/teacher'
import { handleLessonDomainRequest } from './mockParentBackend'

type ApplicationCreate = components['schemas']['ApplicationCreate']
type Application = components['schemas']['Application']
type TeacherProfile = components['schemas']['TeacherProfile']
type TeacherProfileUpdate = components['schemas']['TeacherProfileUpdate']
type CreditRedemption = components['schemas']['CreditRedemption']
type CreditRedemptionList = components['schemas']['CreditRedemptionList']
type CreditItemType = components['schemas']['CreditRedemptionRequest']['itemType']

/** 积分来源事件（T072 信用页来源明细；mock 扩展载荷） */
export interface MockCreditSourceEvent {
  eventType: string
  sourceNo: string
  delta: number
  occurredAt: string
}

/** 三类权益的消耗与参数（与后端 T106 一致：EXPOSURE_QUOTA/PRIORITY_BOOST/FEE_TIER） */
const CREDIT_ITEM_META: Record<
  CreditItemType,
  { costPoints: number; benefitValue: string; description: string; activeDays: number | null }
> = {
  EXPOSURE_QUOTA: { costPoints: 100, benefitValue: '20', description: '额外曝光配额（20 条）', activeDays: 30 },
  PRIORITY_BOOST: { costPoints: 200, benefitValue: '1', description: '派单优先级提升至最高', activeDays: 30 },
  FEE_TIER: { costPoints: 300, benefitValue: 'T2', description: '费率档位提升一档（生效期内新订单）', activeDays: null }
}

export type ApplicationStatus = NonNullable<Application['status']>

export interface MockApplication extends Application {
  applicationNo: string
  status: ApplicationStatus
  rejectReasons: string[]
  submittedAt: string
}

export interface MockResponse {
  status: number
  /** code 允许数字业务码与字符串错误码，data 可选（课次/收入域委托家长端 mock，结构与 MockParentResponse 对齐） */
  body: { code: number | string; message: string; traceId?: string; data?: unknown }
}

export interface MockSnapshot {
  application: MockApplication | null
  profile: TeacherProfile
}

export interface DevTokenResponse {
  token: string
  accountNo: string
  role: string
}

const APPROVED_MESSAGE_GUARD = '审核未通过或资质已过期，禁止修改对外可见信息'

function todayISO(): string {
  return new Date().toISOString().slice(0, 10)
}

function plusDaysISO(days: number): string {
  const d = new Date()
  d.setDate(d.getDate() + days)
  return d.toISOString().slice(0, 10)
}

export class MockTeacherBackend {
  private application: MockApplication | null = null
  private profile: TeacherProfile = {
    teacherNo: 'T20260001',
    displayName: '李老师',
    verifyStatus: 'PENDING',
    subjectCodes: ['MATH'],
    gradeBand: 'JUNIOR',
    styleTags: ['耐心', '启发式'],
    teachYears: 5,
    unitPrice: 30000,
    onlineEnabled: true,
    radiusMeters: 8000,
    creditScore: 92,
    feeTier: 'T1',
    exposureQuota: 50,
    status: 'ACTIVE'
  }
  private tokenSeq = 0
  private appSeq = 0
  /** 契约的 TeacherProfile 返回体不含 availability，mock 单独存储并在响应中附带 */
  private availability: TeacherProfileUpdate['availability'] = []

  /** 积分余额与兑换记录（T072 教师信用页） */
  private availablePoints = 600
  private creditSeq = 0
  private creditRedemptions: CreditRedemption[] = []
  private creditSources: MockCreditSourceEvent[] = [
    { eventType: 'LESSON_DONE', sourceNo: 'L20260001', delta: 10, occurredAt: '2026-11-02T10:00:00Z' },
    { eventType: 'REVIEW_GOOD', sourceNo: 'RV20260007', delta: 5, occurredAt: '2026-11-05T12:00:00Z' },
    { eventType: 'NO_SHOW', sourceNo: 'L20260003', delta: -10, occurredAt: '2026-11-08T09:00:00Z' }
  ]

  /** 切换申请与档案的核验状态（dev 开关核心） */
  private setStatus(status: ApplicationStatus, rejectReasons: string[] = []): void {
    if (this.application) {
      this.application = {
        ...this.application,
        status,
        rejectReasons: status === 'REJECTED' ? [...rejectReasons] : []
      }
    }
    this.profile = {
      ...this.profile,
      verifyStatus: status,
      certExpireAt: status === 'APPROVED' ? plusDaysISO(365) : this.profile.certExpireAt
    }
  }

  submitApplication(body: ApplicationCreate | undefined): MockResponse {
    const create = body as ApplicationCreate | undefined
    if (
      !create ||
      typeof create.realNameRef !== 'string' ||
      !create.realNameRef.trim() ||
      !Array.isArray(create.certificates) ||
      create.certificates.length === 0 ||
      typeof create.education !== 'string' ||
      !create.education.trim() ||
      typeof create.teachYears !== 'number' ||
      !Number.isFinite(create.teachYears) ||
      create.teachYears < 0
    ) {
      return { status: 422, body: { code: 42200, message: '参数校验失败：实名引用、教育背景、教龄与至少一条资质为必填', data: null } }
    }
    this.appSeq += 1
    this.application = {
      applicationNo: `AP2026${String(this.appSeq).padStart(6, '0')}`,
      status: 'PENDING',
      rejectReasons: [],
      submittedAt: new Date().toISOString()
    }
    this.profile = { ...this.profile, verifyStatus: 'PENDING' }
    return { status: 201, body: { code: 0, message: 'OK', data: this.application } }
  }

  getApplication(applicationNo: string): MockResponse {
    if (this.application && this.application.applicationNo === applicationNo) {
      return { status: 200, body: { code: 0, message: 'OK', data: this.application } }
    }
    return { status: 404, body: { code: 40400, message: '申请不存在', data: null } }
  }

  getProfile(): MockResponse {
    return { status: 200, body: { code: 0, message: 'OK', data: { ...this.profile, availability: this.availability } } }
  }

  updateProfile(body: TeacherProfileUpdate | undefined): MockResponse {
    if (this.profile.verifyStatus !== 'APPROVED') {
      return { status: 409, body: { code: 40900, message: APPROVED_MESSAGE_GUARD, data: null } }
    }
    const update = body as TeacherProfileUpdate | undefined
    if (!update || !Array.isArray(update.styleTags) || !Array.isArray(update.availability) || typeof update.unitPrice !== 'number') {
      return { status: 422, body: { code: 42200, message: '参数校验失败：风格标签、可授课时段与单价为必填', data: null } }
    }
    this.profile = {
      ...this.profile,
      styleTags: [...update.styleTags],
      unitPrice: update.unitPrice,
      onlineEnabled: update.onlineEnabled ?? this.profile.onlineEnabled ?? false,
      radiusMeters: update.radiusMeters ?? null
    }
    this.availability = update.availability.map((slot) => ({ ...slot }))
    return { status: 200, body: { code: 0, message: 'OK', data: { ...this.profile, availability: this.availability } } }
  }

  issueDevToken(body: { username?: string; role?: string } | undefined): MockResponse {
    this.tokenSeq += 1
    const username = body?.username?.trim() || 'teacher-dev'
    const data: DevTokenResponse = {
      token: `dev-token-${username}-${this.tokenSeq}`,
      accountNo: `ACC${String(this.tokenSeq).padStart(6, '0')}`,
      role: body?.role || 'TEACHER'
    }
    return { status: 200, body: { code: 0, message: 'OK', data } }
  }

  /** GET /v1/teacher/credit/redemptions：可用积分 + 可兑换权益 + 兑换记录 */
  listCreditRedemptions(): MockResponse {
    const data: CreditRedemptionList = {
      availablePoints: this.availablePoints,
      items: (Object.keys(CREDIT_ITEM_META) as CreditItemType[]).map((itemType) => ({
        itemType,
        costPoints: CREDIT_ITEM_META[itemType].costPoints,
        description: CREDIT_ITEM_META[itemType].description
      })),
      history: this.creditRedemptions.map((item) => ({ ...item }))
    }
    return { status: 200, body: { code: 0, message: 'OK', data } }
  }

  /** GET /v1/teacher/credit/sources：每笔积分来源明细（T072 扩展） */
  listCreditSources(): MockResponse {
    return {
      status: 200,
      body: { code: 0, message: 'OK', data: this.creditSources.map((item) => ({ ...item })) }
    }
  }

  /** POST /v1/teacher/credit/redemptions：白名单 + 余额 + 同类唯一（与后端 T106 对齐） */
  redeemCredit(body: { itemType?: string } | undefined): MockResponse {
    const itemType = body?.itemType
    if (itemType !== 'EXPOSURE_QUOTA' && itemType !== 'PRIORITY_BOOST' && itemType !== 'FEE_TIER') {
      return {
        status: 422,
        body: {
          code: 'CREDIT_ITEM_NOT_ALLOWED',
          message: '权益类型不在白名单（仅曝光配额/派单优先级/费率档位）',
          data: null
        }
      }
    }
    const meta = CREDIT_ITEM_META[itemType]
    if (this.creditRedemptions.some((item) => item.itemType === itemType && item.status === 'APPLIED')) {
      return { status: 409, body: { code: 'CREDIT_ITEM_ACTIVE', message: '同类权益生效期内已兑换', data: null } }
    }
    if (this.availablePoints < meta.costPoints) {
      return {
        status: 409,
        body: {
          code: 'CREDIT_INSUFFICIENT',
          message: `可用积分不足：可用 ${this.availablePoints}，需要 ${meta.costPoints}`,
          data: null
        }
      }
    }
    this.creditSeq += 1
    const remainingPoints = this.availablePoints - meta.costPoints
    const redemption: CreditRedemption = {
      redemptionNo: `CR${String(this.creditSeq).padStart(6, '0')}`,
      itemType,
      costPoints: meta.costPoints,
      benefitValue: meta.benefitValue,
      status: 'APPLIED',
      effectiveFrom: new Date().toISOString(),
      expiresAt:
        meta.activeDays == null
          ? undefined
          : new Date(Date.now() + meta.activeDays * 24 * 3600 * 1000).toISOString(),
      remainingPoints
    }
    this.availablePoints = remainingPoints
    this.creditRedemptions.push(redemption)
    return { status: 201, body: { code: 0, message: 'OK', data: { ...redemption } } }
  }

  /** 重置积分兑换状态（dev 开关） */
  resetCredit(): void {
    this.availablePoints = 600
    this.creditSeq = 0
    this.creditRedemptions = []
  }

  /** 统一入口：按 method+path 分发（path 为契约原始路径，如 /v1/teacher/profile） */
  handle(method: string, path: string, body?: unknown): MockResponse {
    if (method === 'POST' && path === '/v1/auth/token') {
      return this.issueDevToken(body as { username?: string; role?: string } | undefined)
    }
    if (method === 'POST' && path === '/v1/teacher/applications') {
      return this.submitApplication(body as ApplicationCreate | undefined)
    }
    const applicationMatch = /^\/v1\/teacher\/applications\/([^/]+)$/.exec(path)
    if (method === 'GET' && applicationMatch) {
      return this.getApplication(decodeURIComponent(applicationMatch[1]))
    }
    if (method === 'GET' && path === '/v1/teacher/profile') {
      return this.getProfile()
    }
    if (method === 'PUT' && path === '/v1/teacher/profile') {
      return this.updateProfile(body as TeacherProfileUpdate | undefined)
    }
    if (method === 'GET' && path === '/v1/teacher/credit/redemptions') {
      return this.listCreditRedemptions()
    }
    if (method === 'POST' && path === '/v1/teacher/credit/redemptions') {
      return this.redeemCredit(body as { itemType?: string } | undefined)
    }
    if (method === 'GET' && path === '/v1/teacher/credit/sources') {
      return this.listCreditSources()
    }
    // 课次与收入域委托家长端 mock（订单/课次数据所在地）
    const lessonDomain = handleLessonDomainRequest(method, path, body)
    if (lessonDomain) {
      return lessonDomain
    }
    return { status: 404, body: { code: 40400, message: `mock 未实现: ${method} ${path}`, data: null } }
  }

  snapshot(): MockSnapshot {
    return {
      application: this.application ? { ...this.application, rejectReasons: [...this.application.rejectReasons] } : null,
      profile: { ...this.profile }
    }
  }

  approve(): void {
    this.setStatus('APPROVED')
  }

  reject(reasons: string[]): void {
    this.setStatus('REJECTED', reasons)
  }

  expire(): void {
    this.setStatus('EXPIRED')
  }

  reset(): void {
    this.application = null
    this.profile = { ...this.profile, verifyStatus: 'PENDING', certExpireAt: undefined }
    this.resetCredit()
  }
}

const mockBackend = new MockTeacherBackend()

export function handleMockRequest(method: string, path: string, body?: unknown): MockResponse {
  return mockBackend.handle(method, path, body)
}

/** dev 开关：将申请切到 APPROVED（档案同步为已认证，证书有效期 +365 天） */
export function mockApproveApplication(): void {
  mockBackend.approve()
}

/** dev 开关：将申请切到 REJECTED 并附带原因 */
export function mockRejectApplication(reasons: string[]): void {
  mockBackend.reject(reasons)
}

/** dev 开关：将申请切到 EXPIRED（资质过期） */
export function mockExpireApplication(): void {
  mockBackend.expire()
}

/** dev 开关：清空申请并回退档案核验状态（含积分兑换状态） */
export function mockReset(): void {
  mockBackend.reset()
}

/** dev 开关：仅重置积分兑换状态 */
export function mockResetCredit(): void {
  mockBackend.resetCredit()
}

/** 供测试 / 页面调试读取当前内存状态 */
export function mockSnapshot(): MockSnapshot {
  return mockBackend.snapshot()
}
