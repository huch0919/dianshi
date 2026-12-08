/**
 * 家长端内存 mock 后端：仅当 VITE_USE_MOCK === '1' 时由 http.ts 路由到此处
 * （路径不含 /v1/teacher/ 前缀的请求，如 /v1/demands、/v1/matches、/v1/auth/token）。
 * 纯 TypeScript、无浏览器专属 API，可在 node 中直接运行（供冒烟脚本验证）。
 *
 * 能力：
 * - 建档 createDemand → version=1；修改 updateDemand → version+1（旧版本不保留明细，仅推进版本号）
 * - 未成年人（PRIMARY/JUNIOR）建档必须携带监护人授权，否则 422/code=42200
 * - 匹配 createMatch：按「学科∈weakSubjects、学段相符、模式兼容、时段有交集、线下时距离≤检索半径」
 *   过滤，六特征加权打分（SUBJECT 3000 / TIME 2000 / LOCATION 1500 / STYLE 1000 /
 *   SIMILAR_EFFECT 1000 / CREDIT 1500 bps），Σcontribution === totalScore
 * - 候选 <3 位 → 409（契约 Error 结构 + insufficientReason + relaxable 放宽建议）
 * - explain：从匹配快照读回，与首次展示逐项一致
 * - 试课 bookTrial：同一师生仅一次（二次 409 试课优惠已使用），价格=教师单价×50%；
 *   与师生任一侧已有 BOOKED 试课时间重叠 → 409 时段冲突
 * - 试课评价 reviewTrial：GUARDIAN/STUDENT/TEACHER 各一条，同角色二次 409
 * - 退款 refundTrial：202 受理（PROCESSING）→ mock 立即置 DONE 并将试课置 REFUNDED
 * - 订单 createOrder：platformFeeBps=1200，totalAmount=课时×单价；
 *   expectedUnitPrice 与教师明码单价不符 → 409 价格已变化
 * - 托管入账 simulateEscrowDeposit：CREATED 订单 → IN_ESCROW + escrowTxnNo
 *   （真实端由支付回调触发，mock 供「模拟支付入托管」按钮与冒烟脚本使用），
 *   入账成功后自动排课生成 N 节课次（SCHEDULED，seq 1..N，确认截止 = 上课时间 +48h）
 * - 消课域（T063）：finishLesson（dev 开关，教师完课 → PENDING_CONFIRM）→
 *   confirmLesson（PENDING_CONFIRM → CONFIRMED，重复确认幂等返回首次结果，非待确认 409）→
 *   requestOrderRefund（剩余课时×单价计算 amount，consumed 不退；202 PROCESSING → mock 立即 DONE
 *   → 订单 REFUNDED，未消课课次置 CANCELED）
 * - 教师侧读接口 listTeacherLessons / listEarnings（GET /v1/teacher/lessons、/v1/teacher/earnings，
 *   数据取自本端订单与课次内存态，由 mockTeacherBackend 委托调用；台账按已 CONFIRMED/SETTLED
 *   课次生成：gross=unitPrice、platformFee=unitPrice×12%、net=差额、settledAt=确认时间）
 * - dev 开关：approveTeacher（激活停用教师）/ reset（恢复预置数据）
 */
import type { components } from './generated/parent'
import type { components as teacherComponents } from './generated/teacher'
import { ALL_WEEK_WIDE } from '../../modules/parent/matching/relax'

type DemandCreate = components['schemas']['DemandCreate']
type Demand = components['schemas']['Demand']
type Candidate = components['schemas']['Candidate']
type MatchReason = components['schemas']['MatchReason']
type MatchResponse = components['schemas']['MatchResponse']
type Explanation = components['schemas']['Explanation']
type RelaxableCondition = components['schemas']['RelaxableCondition']
type Trial = components['schemas']['Trial']
type ReviewCreate = components['schemas']['ReviewCreate']
type Review = components['schemas']['Review']
type Refund = components['schemas']['Refund']
type Order = components['schemas']['Order']
type OrderDetail = components['schemas']['OrderDetail']
type Lesson = components['schemas']['Lesson']
type LessonMode = components['schemas']['LessonMode']
type TeacherLesson = teacherComponents['schemas']['TeacherLesson']
type EarningsPage = teacherComponents['schemas']['EarningsPage']
type ReviewerRole = ReviewCreate['reviewerRole']
type LessonStatus = NonNullable<Lesson['status']>

export type DemandMode = DemandCreate['mode']
export type GradeBand = DemandCreate['gradeBand']

/** 家长端 mock 教师模型（offlineEnabled / distanceMeters 等为 mock 本地扩展，契约教师档案无此结构） */
export interface MockTeacher {
  teacherNo: string
  displayName: string
  gradeBand: string
  subjectCodes: string[]
  styleTags: string[]
  /** 明码单价（分/课时） */
  unitPrice: number
  onlineEnabled: boolean
  offlineEnabled: boolean
  /** 教师自身授课半径（米），仅用于展示；匹配检索半径为家长侧条件（默认 5000 米） */
  radiusMeters: number
  /** 相对需求地点的固定模拟距离（米）；线上教师为 null */
  distanceMeters: number | null
  creditScore: number
  availableSlots: { dayOfWeek: number; startTime: string; endTime: string }[]
  /** 同年级同类带教案例数 */
  effectCases: number
  /** 案例达成率 0–1 */
  effectRate: number
  /** 平均达成目标所需课次 */
  avgLessons: number
  status: 'ACTIVE' | 'SUSPENDED'
}

export interface MockDemand {
  studentNo: string
  gradeBand: GradeBand
  guardianConsent?: DemandCreate['guardianConsent']
  weakSubjects: string[]
  personalityTags: string[]
  learningGoal: string
  budgetMin: number
  budgetMax: number
  timeSlots: DemandCreate['timeSlots']
  mode: DemandMode
  locationHint?: string
  demandNo: string
  version: number
  createdAt: string
  minorFlag: boolean
  consentStatus: 'GRANTED' | 'REVOKED' | 'EXPIRED' | 'NOT_REQUIRED'
  consentRef: string | null
  maskedFields: string[]
}

export interface MockMatchSnapshot {
  matchNo: string
  demandNo: string
  candidates: Candidate[]
}

/** bookTrial 请求体（契约 POST /v1/trials 内联 schema 的宽松入参形态） */
export interface MockTrialBooking {
  demandNo?: string
  teacherNo?: string
  matchNo?: string
  startAt?: string
  endAt?: string
  mode?: string
}

/** 试课评价请求体（契约 ReviewCreate 的宽松入参形态） */
export interface MockReviewBody {
  reviewerRole?: string
  scores?: Partial<Record<'clarity' | 'patience' | 'effectiveness' | 'punctuality', unknown>>
  content?: string
  proxyByGuardian?: boolean
}

export interface MockTrialReviewRecord {
  reviewNo: string
  reviewerRole: ReviewerRole
  weightBps: number
  proxyFlag: boolean
  createdAt: string
}

export interface MockTrialRecord {
  trialNo: string
  demandNo: string
  teacherNo: string
  matchNo: string | null
  status: NonNullable<Trial['status']>
  price: number
  startAt: string
  endAt: string
  mode: LessonMode
  reviews: MockTrialReviewRecord[]
}

/** createOrder 请求体（契约 POST /v1/orders 内联 schema 的宽松入参形态） */
export interface MockOrderBody {
  demandNo?: string
  teacherNo?: string
  packageLessons?: unknown
  expectedUnitPrice?: unknown
}

export interface MockOrderRecord {
  orderNo: string
  demandNo: string
  teacherNo: string
  status: NonNullable<Order['status']>
  packageLessons: number
  unitPrice: number
  totalAmount: number
  platformFeeBps: number
  escrowTxnNo: string | null
  createdAt: string
}

/** 订单课次记录（消课域内存态；noShow/仲裁字段 mock 暂不触发，保持 null） */
export interface MockLessonRecord {
  lessonNo: string
  orderNo: string
  seqNo: number
  status: LessonStatus
  /** Format: date-time */
  scheduledStart: string
  /** Format: date-time */
  scheduledEnd: string
  /** Format: date-time：家长确认截止（超时未确认转待仲裁） */
  confirmDeadline: string
  /** 确认消课时间；作为教师收入台账的 settledAt */
  confirmedAt: string | null
}

export interface MockRefundRecord {
  refundNo: string
  /** 试课退款关联的试课编号（与 orderNo 二选一） */
  trialNo?: string
  /** 订单退费关联的订单编号（与 trialNo 二选一） */
  orderNo?: string
  amount: number
  status: NonNullable<Refund['status']>
  expectedArrivalDays: number
}

/** requestOrderRefund 请求体（契约 POST /v1/orders/{orderNo}/refunds 内联 schema 的宽松入参形态） */
export interface MockOrderRefundBody {
  reasonCode?: string
  note?: string
}

export interface MockParentSnapshot {
  teachers: MockTeacher[]
  demands: MockDemand[]
  matches: MockMatchSnapshot[]
  trials: MockTrialRecord[]
  orders: MockOrderRecord[]
  lessons: MockLessonRecord[]
  refunds: MockRefundRecord[]
}

export interface DevTokenResponse {
  token: string
  accountNo: string
  role: string
}

/**
 * 家长端 mock 响应体：code 允许契约 Error 结构的字符串错误码（如 409 的 INSUFFICIENT_TEACHERS），
 * 附加字段（insufficientReason/relaxable）直接并入 body（契约 InsufficientTeachers = Error + 附加字段）。
 */
export interface MockParentResponse {
  status: number
  body: { code: number | string; message: string; traceId?: string; data?: unknown } & Record<string, unknown>
}

const GRADE_LABELS: Record<GradeBand, string> = {
  PRIMARY: '小学',
  JUNIOR: '初中',
  SENIOR: '高中',
  ADULT: '成人'
}

const SUBJECT_LABELS: Record<string, string> = {
  CHINESE: '语文',
  MATH: '数学',
  ENGLISH: '英语',
  PHYSICS: '物理',
  CHEMISTRY: '化学',
  BIOLOGY: '生物',
  ART: '美术',
  MUSIC: '音乐',
  PIANO: '钢琴',
  BASKETBALL: '篮球',
  SWIMMING: '游泳',
  CODING: '编程'
}

const MODE_LABELS: Record<DemandMode, string> = {
  ONLINE: '线上',
  OFFLINE: '线下',
  EITHER: '线上或线下'
}

/** 六特征权重（bps），Σ=10000 */
const FEATURE_WEIGHTS = {
  SUBJECT: 3000,
  TIME: 2000,
  LOCATION: 1500,
  STYLE: 1000,
  SIMILAR_EFFECT: 1000,
  CREDIT: 1500
} as const

/** 线下匹配检索半径默认值（米），可经 relaxOverrides.radiusMeters 放宽 */
const DEFAULT_SEARCH_RADIUS = 5000

const MINOR_GRADE_BANDS: GradeBand[] = ['PRIMARY', 'JUNIOR']

/** 试课价 = 教师明码单价 × 50%（首课半价，明码低价） */
const TRIAL_DISCOUNT_RATE = 0.5
/** 平台服务费率（bps），当前档位 1200（契约区间 800–1200） */
const PLATFORM_FEE_BPS = 1200
/** 退款承诺到账工作日数（契约默认 3） */
const REFUND_ARRIVAL_DAYS = 3
/** 三方评价权重（bps）：家长 4000 / 学生 3000 / 教师 3000 */
const REVIEW_WEIGHT_BPS: Record<ReviewerRole, number> = { GUARDIAN: 4000, STUDENT: 3000, TEACHER: 3000 }

/** 消课确认截止窗口：完课/排课 48 小时内未确认转仲裁（契约语义） */
const CONFIRM_WINDOW_MS = 48 * 60 * 60 * 1000
/** 单节课时长（毫秒），mock 按 1 小时排课 */
const LESSON_DURATION_MS = 60 * 60 * 1000
/** 相邻课次排课间隔（毫秒），mock 按每天 1 节顺序排 */
const LESSON_INTERVAL_MS = 24 * 60 * 60 * 1000
/** 仍可消课/退费的「活跃」课次状态 */
const ACTIVE_LESSON_STATUSES: LessonStatus[] = ['SCHEDULED', 'STARTED', 'FINISHED', 'PENDING_CONFIRM']
/** 视为已消课（计入 consumedLessons 与教师台账）的状态 */
const CONSUMED_LESSON_STATUSES: LessonStatus[] = ['CONFIRMED', 'SETTLED']
/** requestRefund 契约 reasonCode 枚举 */
const REFUND_REASON_CODES = ['SWITCH_TEACHER', 'SCHEDULE_CONFLICT', 'EFFECT', 'OTHER'] as const
type RefundReasonCode = (typeof REFUND_REASON_CODES)[number]

const INITIAL_TEACHERS: MockTeacher[] = [
  {
    teacherNo: 'T20260001',
    displayName: '王老师',
    gradeBand: 'JUNIOR',
    subjectCodes: ['MATH'],
    styleTags: ['耐心', '启发式'],
    unitPrice: 30000,
    onlineEnabled: true,
    offlineEnabled: true,
    radiusMeters: 8000,
    distanceMeters: 1500,
    creditScore: 95,
    availableSlots: [
      { dayOfWeek: 3, startTime: '18:00', endTime: '20:00' },
      { dayOfWeek: 6, startTime: '09:00', endTime: '11:00' }
    ],
    effectCases: 12,
    effectRate: 0.8,
    avgLessons: 6,
    status: 'ACTIVE'
  },
  {
    teacherNo: 'T20260002',
    displayName: '陈老师',
    gradeBand: 'JUNIOR',
    subjectCodes: ['MATH'],
    styleTags: ['耐心', '解题技巧'],
    unitPrice: 26000,
    onlineEnabled: true,
    offlineEnabled: false,
    radiusMeters: 0,
    distanceMeters: null,
    creditScore: 88,
    availableSlots: [
      { dayOfWeek: 3, startTime: '19:00', endTime: '21:00' },
      { dayOfWeek: 7, startTime: '19:00', endTime: '21:00' }
    ],
    effectCases: 8,
    effectRate: 0.7,
    avgLessons: 7,
    status: 'ACTIVE'
  },
  {
    teacherNo: 'T20260003',
    displayName: '李老师',
    gradeBand: 'JUNIOR',
    subjectCodes: ['MATH'],
    styleTags: ['游戏化'],
    unitPrice: 22000,
    onlineEnabled: false,
    offlineEnabled: true,
    radiusMeters: 5000,
    distanceMeters: 3800,
    creditScore: 82,
    availableSlots: [
      { dayOfWeek: 6, startTime: '09:00', endTime: '11:00' },
      { dayOfWeek: 7, startTime: '14:00', endTime: '16:00' }
    ],
    effectCases: 5,
    effectRate: 0.65,
    avgLessons: 8,
    status: 'ACTIVE'
  },
  {
    teacherNo: 'T20260004',
    displayName: '张老师',
    gradeBand: 'JUNIOR',
    subjectCodes: ['ENGLISH'],
    styleTags: ['口语强化'],
    unitPrice: 28000,
    onlineEnabled: true,
    offlineEnabled: false,
    radiusMeters: 0,
    distanceMeters: null,
    creditScore: 90,
    availableSlots: [
      { dayOfWeek: 2, startTime: '19:00', endTime: '21:00' },
      { dayOfWeek: 4, startTime: '19:00', endTime: '21:00' }
    ],
    effectCases: 9,
    effectRate: 0.75,
    avgLessons: 5,
    status: 'SUSPENDED'
  },
  {
    teacherNo: 'T20260005',
    displayName: '刘老师',
    gradeBand: 'PRIMARY',
    subjectCodes: ['CHINESE'],
    styleTags: ['阅读写作'],
    unitPrice: 18000,
    onlineEnabled: false,
    offlineEnabled: true,
    radiusMeters: 3000,
    distanceMeters: 2500,
    creditScore: 85,
    availableSlots: [{ dayOfWeek: 6, startTime: '14:00', endTime: '16:00' }],
    effectCases: 6,
    effectRate: 0.7,
    avgLessons: 9,
    status: 'ACTIVE'
  },
  {
    teacherNo: 'T20260006',
    displayName: '赵老师',
    gradeBand: 'SENIOR',
    subjectCodes: ['MATH'],
    styleTags: ['严格', '竞赛辅导'],
    unitPrice: 40000,
    onlineEnabled: true,
    offlineEnabled: true,
    radiusMeters: 10000,
    distanceMeters: 6200,
    creditScore: 93,
    availableSlots: [
      { dayOfWeek: 5, startTime: '18:00', endTime: '21:00' },
      { dayOfWeek: 7, startTime: '09:00', endTime: '12:00' }
    ],
    effectCases: 15,
    effectRate: 0.85,
    avgLessons: 4,
    status: 'ACTIVE'
  }
]

const TIME_REASONS_NOTE = '（中性分）'

function isMinorGradeBand(gradeBand: GradeBand): boolean {
  return MINOR_GRADE_BANDS.includes(gradeBand)
}

function isHHmm(value: unknown): value is string {
  return typeof value === 'string' && /^([01]\d|2[0-3]):[0-5]\d$/.test(value)
}

function slotLabel(slot: { dayOfWeek?: number; startTime?: string; endTime?: string }): string {
  const day = typeof slot.dayOfWeek === 'number' && slot.dayOfWeek >= 1 && slot.dayOfWeek <= 7 ? slot.dayOfWeek : 1
  return `周${'一二三四五六日'[day - 1]} ${slot.startTime ?? ''}–${slot.endTime ?? ''}`
}

function slotsOverlap(
  a: { dayOfWeek?: number; startTime?: string; endTime?: string },
  b: { dayOfWeek?: number; startTime?: string; endTime?: string }
): boolean {
  if (a.dayOfWeek !== b.dayOfWeek) return false
  if (!isHHmm(a.startTime) || !isHHmm(a.endTime) || !isHHmm(b.startTime) || !isHHmm(b.endTime)) return false
  return a.startTime < b.endTime && b.startTime < a.endTime
}

function subjectLabel(code: string): string {
  return SUBJECT_LABELS[code] ?? code
}

function clamp01(value: number): number {
  return Math.min(1, Math.max(0, value))
}

/** 契约未定义 relaxOverrides，mock 本地扩展类型（与 parentApi.ts 的 RelaxOverrides 结构一致） */
export interface MockRelaxOverrides {
  radiusMeters?: number
  timeSlots?: { dayOfWeek?: number; startTime?: string; endTime?: string }[]
  styleTags?: string[]
  budgetMax?: number
  onlineOnly?: boolean
}

export interface MatchMockBody {
  demandNo?: string
  limit?: number
  relaxOverrides?: MockRelaxOverrides
}

export class MockParentBackend {
  private teachers: MockTeacher[] = INITIAL_TEACHERS.map((t) => ({ ...t, availableSlots: t.availableSlots.map((s) => ({ ...s })), styleTags: [...t.styleTags], subjectCodes: [...t.subjectCodes] }))
  private demands: MockDemand[] = []
  private matches: MockMatchSnapshot[] = []
  private trials: MockTrialRecord[] = []
  private orders: MockOrderRecord[] = []
  private lessons: MockLessonRecord[] = []
  private refunds: MockRefundRecord[] = []
  private demandSeq = 0
  private matchSeq = 0
  private tokenSeq = 0
  private trialSeq = 0
  private reviewSeq = 0
  private refundSeq = 0
  private orderSeq = 0
  private escrowSeq = 0
  private lessonSeq = 0
  /** 行程共享状态（T083）：lessonNo → 共享开关与预计到达分钟数 */
  private tripShare = new Map<string, { enabled: boolean; etaMinutes: number; updatedAt: string }>()
  /** 求助记录（T083）：lessonNo → 最近一次触发（5 分钟内合并） */
  private sosRecords = new Map<string, { sosNo: string; triggeredAt: string; triggeredAtMs: number }>()
  private sosSeq = 0

  private nextDemandNo(): string {
    this.demandSeq += 1
    return `D2026${String(this.demandSeq).padStart(6, '0')}`
  }

  private nextMatchNo(): string {
    this.matchSeq += 1
    return `M2026${String(this.matchSeq).padStart(6, '0')}`
  }

  private nextTrialNo(): string {
    this.trialSeq += 1
    return `TR2026${String(this.trialSeq).padStart(6, '0')}`
  }

  private nextReviewNo(): string {
    this.reviewSeq += 1
    return `RV2026${String(this.reviewSeq).padStart(6, '0')}`
  }

  private nextRefundNo(): string {
    this.refundSeq += 1
    return `RF2026${String(this.refundSeq).padStart(6, '0')}`
  }

  private nextOrderNo(): string {
    this.orderSeq += 1
    return `O2026${String(this.orderSeq).padStart(6, '0')}`
  }

  private nextEscrowTxnNo(): string {
    this.escrowSeq += 1
    return `ESC2026${String(this.escrowSeq).padStart(6, '0')}`
  }

  private nextLessonNo(): string {
    this.lessonSeq += 1
    return `L2026${String(this.lessonSeq).padStart(6, '0')}`
  }

  private nextConsentRef(): string {
    this.demandSeq += 1
    return `GC2026${String(this.demandSeq).padStart(6, '0')}`
  }

  /** 参数校验：返回错误信息，通过返回空串 */
  private validateDemand(body: DemandCreate | undefined): string {
    const demand = body as DemandCreate | undefined
    if (!demand || typeof demand !== 'object') {
      return '参数校验失败：请求体不能为空'
    }
    if (typeof demand.studentNo !== 'string' || !demand.studentNo.trim()) {
      return '参数校验失败：学生昵称 studentNo 为必填'
    }
    if (!demand.gradeBand || !(demand.gradeBand in GRADE_LABELS)) {
      return '参数校验失败：学段 gradeBand 取值不合法'
    }
    if (!Array.isArray(demand.weakSubjects) || demand.weakSubjects.length === 0) {
      return '参数校验失败：薄弱科目 weakSubjects 至少选择一门'
    }
    if (!Array.isArray(demand.personalityTags)) {
      return '参数校验失败：性格标签 personalityTags 需为数组'
    }
    if (typeof demand.learningGoal !== 'string' || !demand.learningGoal.trim()) {
      return '参数校验失败：学习目标 learningGoal 为必填'
    }
    if (
      typeof demand.budgetMin !== 'number' ||
      typeof demand.budgetMax !== 'number' ||
      demand.budgetMin < 0 ||
      demand.budgetMax < demand.budgetMin
    ) {
      return '参数校验失败：预算区间不合法（budgetMin ≤ budgetMax 且非负）'
    }
    if (!Array.isArray(demand.timeSlots) || demand.timeSlots.length === 0) {
      return '参数校验失败：可上课时段 timeSlots 至少填写一行'
    }
    for (const slot of demand.timeSlots) {
      const day = slot?.dayOfWeek
      const startTime = slot?.startTime
      const endTime = slot?.endTime
      if (typeof day !== 'number' || day < 1 || day > 7 || !Number.isInteger(day)) {
        return '参数校验失败：时段星期取值需为 1–7'
      }
      if (!isHHmm(startTime) || !isHHmm(endTime) || startTime >= endTime) {
        return '参数校验失败：时段起止时间需为 HH:mm 且开始早于结束'
      }
    }
    if (!demand.mode || !(demand.mode in MODE_LABELS)) {
      return '参数校验失败：授课模式 mode 取值不合法'
    }
    if (demand.mode === 'OFFLINE' && (typeof demand.locationHint !== 'string' || !demand.locationHint.trim())) {
      return '参数校验失败：线下授课需填写地点提示 locationHint'
    }
    if (isMinorGradeBand(demand.gradeBand)) {
      const consent = demand.guardianConsent
      if (
        !consent ||
        consent.confirmed !== true ||
        typeof consent.policyVersion !== 'string' ||
        !consent.policyVersion.trim()
      ) {
        return '未成年人需监护人授权（MINOR_CONSENT_REQUIRED）'
      }
    }
    return ''
  }

  private toDemand(demand: MockDemand): Demand {
    return { ...demand } as unknown as Demand
  }

  /** 创建需求档案：minorFlag/consentStatus 由服务端依据 gradeBand 判定 */
  createDemand(body: DemandCreate | undefined): MockParentResponse {
    const invalid = this.validateDemand(body)
    if (invalid) {
      return { status: 422, body: { code: 42200, message: invalid, data: null } }
    }
    const create = body as DemandCreate
    const minorFlag = isMinorGradeBand(create.gradeBand)
    const demandNo = this.nextDemandNo()
    const consentRef = minorFlag ? this.nextConsentRef() : null
    const record: MockDemand = {
      studentNo: create.studentNo,
      gradeBand: create.gradeBand,
      guardianConsent: minorFlag
        ? {
            confirmed: true,
            policyVersion: create.guardianConsent?.policyVersion ?? '',
            channel: create.guardianConsent?.channel
          }
        : undefined,
      weakSubjects: [...create.weakSubjects],
      personalityTags: [...create.personalityTags],
      learningGoal: create.learningGoal,
      budgetMin: create.budgetMin,
      budgetMax: create.budgetMax,
      timeSlots: create.timeSlots.map((slot) => ({ ...slot })),
      mode: create.mode,
      locationHint: create.locationHint,
      demandNo,
      version: 1,
      createdAt: new Date().toISOString(),
      minorFlag,
      consentStatus: minorFlag ? 'GRANTED' : 'NOT_REQUIRED',
      consentRef,
      maskedFields: minorFlag ? ['studentRealName'] : []
    }
    this.demands.push(record)
    return { status: 201, body: { code: 0, message: 'OK', data: this.toDemand(record) } }
  }

  /** 列出当前家长名下有效需求档案摘要（GET /v1/demands，供匹配页选择发起） */
  listDemands(): MockParentResponse {
    const data = [...this.demands]
      .sort((a, b) => (a.demandNo < b.demandNo ? -1 : 1))
      .map((d) => ({
        demandNo: d.demandNo,
        studentNo: d.studentNo,
        gradeBand: d.gradeBand,
        weakSubjects: [...d.weakSubjects],
        mode: d.mode,
        version: d.version,
        minorFlag: d.minorFlag
      }))
    return { status: 200, body: { code: 0, message: 'OK', data } }
  }

  /** 修改档案：生成新版本（version+1），旧版本保留语义上仅推进版本号 */
  updateDemand(demandNo: string, body: DemandCreate | undefined): MockParentResponse {
    const record = this.demands.find((d) => d.demandNo === demandNo)
    if (!record) {
      return { status: 404, body: { code: 40400, message: '需求档案不存在', data: null } }
    }
    const invalid = this.validateDemand(body)
    if (invalid) {
      return { status: 422, body: { code: 42200, message: invalid, data: null } }
    }
    const update = body as DemandCreate
    const minorFlag = isMinorGradeBand(update.gradeBand)
    Object.assign(record, {
      studentNo: update.studentNo,
      gradeBand: update.gradeBand,
      guardianConsent: minorFlag
        ? {
            confirmed: true,
            policyVersion: update.guardianConsent?.policyVersion ?? '',
            channel: update.guardianConsent?.channel
          }
        : undefined,
      weakSubjects: [...update.weakSubjects],
      personalityTags: [...update.personalityTags],
      learningGoal: update.learningGoal,
      budgetMin: update.budgetMin,
      budgetMax: update.budgetMax,
      timeSlots: update.timeSlots.map((slot) => ({ ...slot })),
      mode: update.mode,
      locationHint: update.locationHint,
      minorFlag,
      consentStatus: minorFlag ? 'GRANTED' : 'NOT_REQUIRED',
      consentRef: minorFlag ? record.consentRef ?? this.nextConsentRef() : null,
      maskedFields: minorFlag ? ['studentRealName'] : [],
      version: record.version + 1
    } satisfies Partial<MockDemand>)
    return { status: 200, body: { code: 0, message: 'OK', data: this.toDemand(record) } }
  }

  /** 六特征打分：Σcontribution === totalScore（逐项取整后求和） */
  private buildReasons(teacher: MockTeacher, demand: MockDemand, effectiveTimeSlots: MockDemand['timeSlots'], servingOffline: boolean): MatchReason[] {
    const reasons: MatchReason[] = []

    // SUBJECT 3000
    const matchedSubjects = demand.weakSubjects.filter((s) => teacher.subjectCodes.includes(s))
    const subjectRatio = Math.min(1, matchedSubjects.length / Math.max(1, demand.weakSubjects.length))
    const subjectScore = 0.8 + 0.2 * subjectRatio
    reasons.push({
      featureCode: 'SUBJECT',
      featureLabel: '学科匹配',
      weightBps: FEATURE_WEIGHTS.SUBJECT,
      contribution: Math.round(FEATURE_WEIGHTS.SUBJECT * subjectScore),
      evidence: `薄弱科目命中 ${matchedSubjects.length}/${demand.weakSubjects.length} 项（${matchedSubjects
        .map(subjectLabel)
        .join('、')}），同年级带教 ${teacher.effectCases} 名`
    })

    // TIME 2000：以「教师可授课 ∩ 有效检索时段」为准（放宽时段后仍能如实反映匹配）
    const matchedSlots = teacher.availableSlots.filter((t) => effectiveTimeSlots.some((e) => slotsOverlap(e, t)))
    const timeRatio = Math.min(1, matchedSlots.length / Math.max(1, demand.timeSlots.length))
    const timeScore = 0.5 + 0.5 * timeRatio
    reasons.push({
      featureCode: 'TIME',
      featureLabel: '时段契合',
      weightBps: FEATURE_WEIGHTS.TIME,
      contribution: Math.round(FEATURE_WEIGHTS.TIME * timeScore),
      evidence:
        matchedSlots.length > 0
          ? `可上课时段与需求交集 ${matchedSlots.length} 段（如 ${slotLabel(matchedSlots[0])}）`
          : '可上课时段数据不足，按基础分计'
    })

    // LOCATION 1500
    if (servingOffline && typeof teacher.distanceMeters === 'number') {
      const locationScore = clamp01(1 - teacher.distanceMeters / 15000)
      reasons.push({
        featureCode: 'LOCATION',
        featureLabel: '距离便利',
        weightBps: FEATURE_WEIGHTS.LOCATION,
        contribution: Math.round(FEATURE_WEIGHTS.LOCATION * locationScore),
        evidence: `距需求地点 ${(teacher.distanceMeters / 1000).toFixed(1)} 公里，在授课半径 ${(
          teacher.radiusMeters / 1000
        ).toFixed(0)} 公里内`
      })
    } else {
      reasons.push({
        featureCode: 'LOCATION',
        featureLabel: '距离便利',
        weightBps: FEATURE_WEIGHTS.LOCATION,
        contribution: Math.round(FEATURE_WEIGHTS.LOCATION * 0.5),
        evidence: `线上授课，暂无线下距离数据${TIME_REASONS_NOTE}`,
        coldStart: true
      })
    }

    // STYLE 1000
    const styleOverlap = demand.personalityTags.filter((tag) => teacher.styleTags.includes(tag))
    if (demand.personalityTags.length > 0 && styleOverlap.length > 0) {
      const styleScore = 0.6 + 0.4 * (styleOverlap.length / demand.personalityTags.length)
      reasons.push({
        featureCode: 'STYLE',
        featureLabel: '风格相容',
        weightBps: FEATURE_WEIGHTS.STYLE,
        contribution: Math.round(FEATURE_WEIGHTS.STYLE * styleScore),
        evidence: `风格标签重合 ${styleOverlap.length} 项（${styleOverlap.join('、')}）`
      })
    } else {
      reasons.push({
        featureCode: 'STYLE',
        featureLabel: '风格相容',
        weightBps: FEATURE_WEIGHTS.STYLE,
        contribution: Math.round(FEATURE_WEIGHTS.STYLE * 0.5),
        evidence: `风格偏好数据不足，按中性分计${TIME_REASONS_NOTE}`,
        coldStart: true
      })
    }

    // SIMILAR_EFFECT 1000
    if (teacher.effectCases > 0) {
      const effectScore = 0.5 + 0.5 * clamp01(teacher.effectRate)
      reasons.push({
        featureCode: 'SIMILAR_EFFECT',
        featureLabel: '同类案例',
        weightBps: FEATURE_WEIGHTS.SIMILAR_EFFECT,
        contribution: Math.round(FEATURE_WEIGHTS.SIMILAR_EFFECT * effectScore),
        evidence: `带过同年级同类学生 ${teacher.effectCases} 名，平均 ${teacher.avgLessons} 次课达成目标（达成率 ${Math.round(
          teacher.effectRate * 100
        )}%）`
      })
    } else {
      reasons.push({
        featureCode: 'SIMILAR_EFFECT',
        featureLabel: '同类案例',
        weightBps: FEATURE_WEIGHTS.SIMILAR_EFFECT,
        contribution: Math.round(FEATURE_WEIGHTS.SIMILAR_EFFECT * 0.5),
        evidence: `暂无同年级同类带教数据${TIME_REASONS_NOTE}`,
        coldStart: true
      })
    }

    // CREDIT 1500
    reasons.push({
      featureCode: 'CREDIT',
      featureLabel: '信用分',
      weightBps: FEATURE_WEIGHTS.CREDIT,
      contribution: Math.round(FEATURE_WEIGHTS.CREDIT * clamp01(teacher.creditScore / 100)),
      evidence: `信用分 ${teacher.creditScore}/100，近 90 天无违规记录`
    })

    return reasons
  }

  /** 单维度放宽后的模式兼容判定（仅用于 relaxable 估算，不改变过滤主逻辑） */
  private modeCompatible(
    teacher: MockTeacher,
    demand: MockDemand,
    onlineOnly: boolean,
    radiusCap: number
  ): boolean {
    const canOnline = teacher.onlineEnabled && (demand.mode !== 'OFFLINE' || onlineOnly)
    const canOffline =
      teacher.offlineEnabled &&
      demand.mode !== 'ONLINE' &&
      typeof teacher.distanceMeters === 'number' &&
      teacher.distanceMeters <= radiusCap
    return canOnline || canOffline
  }

  /** 估算单维度放宽可新增的候选数，生成 relaxable 建议列表 */
  private buildRelaxable(demand: MockDemand, overrides: MockRelaxOverrides): RelaxableCondition[] {
    const onlineOnly = overrides.onlineOnly === true
    const radiusCap = typeof overrides.radiusMeters === 'number' && overrides.radiusMeters > 0 ? overrides.radiusMeters : DEFAULT_SEARCH_RADIUS
    const effectiveTimeSlots =
      Array.isArray(overrides.timeSlots) && overrides.timeSlots.length > 0 ? overrides.timeSlots : demand.timeSlots

    const onlineSet: MockTeacher[] = []
    const distanceSet: MockTeacher[] = []
    const timeSet: MockTeacher[] = []

    for (const teacher of this.teachers) {
      if (teacher.status !== 'ACTIVE') continue
      const subjectOK = teacher.subjectCodes.some((s) => demand.weakSubjects.includes(s))
      const gradeOK = teacher.gradeBand === demand.gradeBand
      if (!subjectOK || !gradeOK) continue // 学科/学段不可放宽
      const timeOK = teacher.availableSlots.some((t) => effectiveTimeSlots.some((e) => slotsOverlap(e, t)))
      const modeOK = this.modeCompatible(teacher, demand, onlineOnly, radiusCap)

      if (timeOK && !modeOK) {
        // 仅模式不可行：先看放宽线上（追加允许线上授课），再看放宽检索半径
        if (this.modeCompatible(teacher, demand, true, radiusCap)) {
          onlineSet.push(teacher)
        } else if (demand.mode !== 'ONLINE' && typeof teacher.distanceMeters === 'number' && teacher.distanceMeters > radiusCap) {
          distanceSet.push(teacher)
        }
      } else if (!timeOK && modeOK) {
        // 仅时段不可行：放宽为全周宽时段后必然有交集
        if (teacher.availableSlots.some((t) => ALL_WEEK_WIDE.some((e) => slotsOverlap(e, t)))) {
          timeSet.push(teacher)
        }
      }
    }

    const relaxable: RelaxableCondition[] = []
    if (onlineSet.length > 0) {
      relaxable.push({
        code: 'ONLINE',
        currentValue: demand.mode === 'OFFLINE' ? '仅线下授课' : '当前模式',
        suggestedValue: '追加允许线上授课',
        estimatedNewCandidates: onlineSet.length
      })
    }
    if (distanceSet.length > 0) {
      const maxDistance = Math.max(...distanceSet.map((t) => t.distanceMeters as number))
      const suggested = Math.max(6000, Math.ceil(maxDistance / 1000) * 1000)
      relaxable.push({
        code: 'DISTANCE',
        currentValue: `检索半径 ${radiusCap} 米`,
        suggestedValue: `放宽至 ${suggested} 米内`,
        estimatedNewCandidates: distanceSet.length
      })
    }
    if (timeSet.length > 0) {
      relaxable.push({
        code: 'TIME',
        currentValue: demand.timeSlots.map(slotLabel).join('、'),
        suggestedValue: '每周一至周日 08:00–22:00 全时段',
        estimatedNewCandidates: timeSet.length
      })
    }
    return relaxable.sort((a, b) => b.estimatedNewCandidates - a.estimatedNewCandidates)
  }

  /** 发起匹配：过滤 + 打分 + 排序；候选 <3 位时返回契约 Error 结构的 409 */
  createMatch(body: MatchMockBody | undefined): MockParentResponse {
    const match = body as MatchMockBody | undefined
    const demand = this.demands.find((d) => d.demandNo === match?.demandNo)
    if (!demand) {
      return { status: 404, body: { code: 40400, message: '需求档案不存在', data: null } }
    }
    const limit = match?.limit ?? 5
    if (!Number.isInteger(limit) || limit < 3 || limit > 5) {
      return { status: 422, body: { code: 42200, message: '参数校验失败：limit 取值需为 3–5', data: null } }
    }
    const overrides = match?.relaxOverrides ?? {}

    const onlineOnly = overrides.onlineOnly === true
    const radiusCap = typeof overrides.radiusMeters === 'number' && overrides.radiusMeters > 0 ? overrides.radiusMeters : DEFAULT_SEARCH_RADIUS
    const effectiveTimeSlots =
      Array.isArray(overrides.timeSlots) && overrides.timeSlots.length > 0 ? overrides.timeSlots : demand.timeSlots

    type Scored = { teacher: MockTeacher; servingOffline: boolean; reasons: MatchReason[]; totalScore: number }
    const passing: Scored[] = []

    for (const teacher of this.teachers) {
      if (teacher.status !== 'ACTIVE') continue
      const subjectOK = teacher.subjectCodes.some((s) => demand.weakSubjects.includes(s))
      const gradeOK = teacher.gradeBand === demand.gradeBand
      const timeOK = teacher.availableSlots.some((t) => effectiveTimeSlots.some((e) => slotsOverlap(e, t)))
      const modeOK = this.modeCompatible(teacher, demand, onlineOnly, radiusCap)
      if (!subjectOK || !gradeOK || !timeOK || !modeOK) continue
      const servingOffline =
        teacher.offlineEnabled &&
        demand.mode !== 'ONLINE' &&
        typeof teacher.distanceMeters === 'number' &&
        teacher.distanceMeters <= radiusCap
      const reasons = this.buildReasons(teacher, demand, effectiveTimeSlots, servingOffline)
      const totalScore = reasons.reduce((sum, reason) => sum + reason.contribution, 0)
      passing.push({ teacher, servingOffline, reasons, totalScore })
    }

    if (passing.length < 3) {
      const relaxable = this.buildRelaxable(demand, overrides)
      const insufficientReason =
        `按当前条件（${GRADE_LABELS[demand.gradeBand]}学段 · ${demand.weakSubjects
          .map(subjectLabel)
          .join('、')} · ${MODE_LABELS[demand.mode]}）筛选后可用教师仅 ${passing.length} 位，少于最低 3 位`
      return {
        status: 409,
        body: {
          code: 'INSUFFICIENT_TEACHERS',
          message: '当前条件下可推荐教师不足',
          traceId: 'mock-trace-insufficient',
          insufficientReason,
          relaxable
        }
      }
    }

    passing.sort(
      (a, b) => b.totalScore - a.totalScore || b.teacher.creditScore - a.teacher.creditScore
    )
    const candidates: Candidate[] = passing.slice(0, limit).map(({ teacher, servingOffline, reasons, totalScore }) => ({
      teacherNo: teacher.teacherNo,
      displayName: teacher.displayName,
      gradeBand: teacher.gradeBand,
      styleTags: [...teacher.styleTags],
      unitPrice: teacher.unitPrice,
      availableSlots: teacher.availableSlots.map((slot) => ({ ...slot })),
      distanceMeters: servingOffline ? teacher.distanceMeters : null,
      onlineEnabled: teacher.onlineEnabled,
      creditScore: teacher.creditScore,
      totalScore,
      reasons
    }))

    const matchNo = this.nextMatchNo()
    const snapshot: MockMatchSnapshot = { matchNo, demandNo: demand.demandNo, candidates }
    this.matches.push(snapshot)
    const response: MatchResponse = { matchNo, weightVersion: 'w2026.11', candidates }
    return { status: 200, body: { code: 0, message: 'OK', data: response } }
  }

  /** 追问「为什么推荐他」：从匹配快照读回，与首次展示逐项一致 */
  explain(matchNo: string, teacherNo: string): MockParentResponse {
    const snapshot = this.matches.find((m) => m.matchNo === matchNo)
    if (!snapshot) {
      return { status: 404, body: { code: 40400, message: '匹配记录不存在', data: null } }
    }
    const candidate = snapshot.candidates.find((c) => c.teacherNo === teacherNo)
    if (!candidate) {
      return { status: 404, body: { code: 40400, message: '该教师不在本次匹配结果中', data: null } }
    }
    const explanation: Explanation = {
      teacherNo: candidate.teacherNo,
      totalScore: candidate.totalScore,
      coldStart: candidate.reasons.some((reason) => reason.coldStart === true),
      reasons: candidate.reasons.map((reason) => ({ ...reason }))
    }
    return { status: 200, body: { code: 0, message: 'OK', data: explanation } }
  }

  /** 参数校验：startAt/endAt 需为合法时间且开始早于结束，返回错误信息，通过返回空串 */
  private validateTrialTime(startAt: unknown, endAt: unknown): string {
    const startMs = Date.parse(typeof startAt === 'string' ? startAt : '')
    const endMs = Date.parse(typeof endAt === 'string' ? endAt : '')
    if (Number.isNaN(startMs) || Number.isNaN(endMs)) {
      return '参数校验失败：startAt/endAt 需为 ISO datetime（如 2026-12-10T18:00:00）'
    }
    if (startMs >= endMs) {
      return '参数校验失败：试课开始时间需早于结束时间'
    }
    return ''
  }

  /** 预约试课：同一师生仅享一次低价试课（price=教师单价×50%）；时段与该教师已有试课重叠 → 409 */
  bookTrial(body: MockTrialBooking | undefined): MockParentResponse {
    const booking = body ?? {}
    if (typeof booking.demandNo !== 'string' || !booking.demandNo.trim()) {
      return { status: 422, body: { code: 42200, message: '参数校验失败：demandNo 为必填', data: null } }
    }
    if (typeof booking.teacherNo !== 'string' || !booking.teacherNo.trim()) {
      return { status: 422, body: { code: 42200, message: '参数校验失败：teacherNo 为必填', data: null } }
    }
    if (booking.mode !== 'ONLINE' && booking.mode !== 'OFFLINE') {
      return { status: 422, body: { code: 42200, message: '参数校验失败：mode 取值需为 ONLINE 或 OFFLINE', data: null } }
    }
    const invalidTime = this.validateTrialTime(booking.startAt, booking.endAt)
    if (invalidTime) {
      return { status: 422, body: { code: 42200, message: invalidTime, data: null } }
    }
    if (!this.demands.some((d) => d.demandNo === booking.demandNo)) {
      return { status: 404, body: { code: 40400, message: '需求档案不存在', data: null } }
    }
    const teacher = this.teachers.find((t) => t.teacherNo === booking.teacherNo)
    if (!teacher) {
      return { status: 404, body: { code: 40400, message: '教师不存在', data: null } }
    }
    const used = this.trials.find((t) => t.demandNo === booking.demandNo && t.teacherNo === booking.teacherNo)
    if (used) {
      return {
        status: 409,
        body: { code: 'TRIAL_OFFER_USED', message: '试课优惠已使用：同一师生仅可享一次低价试课', data: null }
      }
    }
    const startMs = Date.parse(booking.startAt as string)
    const endMs = Date.parse(booking.endAt as string)
    const conflict = this.trials.find(
      (t) =>
        t.status === 'BOOKED' &&
        Date.parse(t.startAt) < endMs &&
        startMs < Date.parse(t.endAt) &&
        (t.teacherNo === booking.teacherNo || t.demandNo === booking.demandNo)
    )
    if (conflict) {
      return {
        status: 409,
        body: {
          code: 'TRIAL_SLOT_CONFLICT',
          message: `时段冲突：所选时段与已有试课（${conflict.trialNo}）重叠，请更换时段`,
          data: null
        }
      }
    }
    const trial: MockTrialRecord = {
      trialNo: this.nextTrialNo(),
      demandNo: booking.demandNo,
      teacherNo: booking.teacherNo,
      matchNo: typeof booking.matchNo === 'string' && booking.matchNo ? booking.matchNo : null,
      status: 'BOOKED',
      price: Math.round(teacher.unitPrice * TRIAL_DISCOUNT_RATE),
      startAt: booking.startAt as string,
      endAt: booking.endAt as string,
      mode: booking.mode,
      reviews: []
    }
    this.trials.push(trial)
    const data: Trial = {
      trialNo: trial.trialNo,
      status: 'BOOKED',
      price: trial.price,
      startAt: trial.startAt,
      endAt: trial.endAt
    }
    return { status: 201, body: { code: 0, message: 'OK', data } }
  }

  /** 试课三方评价：GUARDIAN/STUDENT/TEACHER 各一条；同角色二次 409 */
  reviewTrial(trialNo: string, body: MockReviewBody | undefined): MockParentResponse {
    const trial = this.trials.find((t) => t.trialNo === trialNo)
    if (!trial) {
      return { status: 404, body: { code: 40400, message: '试课记录不存在', data: null } }
    }
    const review = body ?? {}
    const role = review.reviewerRole
    if (role !== 'GUARDIAN' && role !== 'STUDENT' && role !== 'TEACHER') {
      return { status: 422, body: { code: 42200, message: '参数校验失败：reviewerRole 取值需为 GUARDIAN/STUDENT/TEACHER', data: null } }
    }
    const scores = review.scores ?? {}
    const dims = ['clarity', 'patience', 'effectiveness', 'punctuality'] as const
    for (const dim of dims) {
      const value = scores[dim]
      if (typeof value !== 'number' || !Number.isInteger(value) || value < 1 || value > 5) {
        return { status: 422, body: { code: 42200, message: `参数校验失败：评分 ${dim} 需为 1–5 整数`, data: null } }
      }
    }
    if (review.content !== undefined && (typeof review.content !== 'string' || review.content.length > 1000)) {
      return { status: 422, body: { code: 42200, message: '参数校验失败：评价内容 content 不可超过 1000 字', data: null } }
    }
    if (trial.reviews.some((r) => r.reviewerRole === role)) {
      return {
        status: 409,
        body: { code: 'REVIEW_ALREADY_SUBMITTED', message: '该角色已提交过本次试课评价', data: null }
      }
    }
    const record: MockTrialReviewRecord = {
      reviewNo: this.nextReviewNo(),
      reviewerRole: role,
      weightBps: REVIEW_WEIGHT_BPS[role],
      proxyFlag: role === 'STUDENT' && review.proxyByGuardian === true,
      createdAt: new Date().toISOString()
    }
    trial.reviews.push(record)
    const data: Review = {
      reviewNo: record.reviewNo,
      reviewerRole: record.reviewerRole,
      weightBps: record.weightBps,
      proxyFlag: record.proxyFlag,
      createdAt: record.createdAt
    }
    return { status: 201, body: { code: 0, message: 'OK', data } }
  }

  /** 首课不满意全额退款：202 受理（PROCESSING）→ mock 立即置 DONE，试课置 REFUNDED */
  refundTrial(trialNo: string): MockParentResponse {
    const trial = this.trials.find((t) => t.trialNo === trialNo)
    if (!trial) {
      return { status: 404, body: { code: 40400, message: '试课记录不存在', data: null } }
    }
    if (trial.status === 'REFUNDED') {
      return { status: 409, body: { code: 40900, message: '该试课已退款，不可重复申请', data: null } }
    }
    const refundNo = this.nextRefundNo()
    const record: MockRefundRecord = {
      refundNo,
      trialNo,
      amount: trial.price,
      status: 'PROCESSING',
      expectedArrivalDays: REFUND_ARRIVAL_DAYS
    }
    this.refunds.push(record)
    trial.status = 'REFUNDED'
    record.status = 'DONE' // mock 立即到账完成（真实端 3 个工作日内原路退回）
    const data: Refund = {
      refundNo,
      amount: record.amount,
      status: 'PROCESSING',
      expectedArrivalDays: REFUND_ARRIVAL_DAYS
    }
    return { status: 202, body: { code: 0, message: '退款受理', data } }
  }

  private toOrderPayload(order: MockOrderRecord): Order {
    return {
      orderNo: order.orderNo,
      status: order.status,
      packageLessons: order.packageLessons,
      unitPrice: order.unitPrice,
      totalAmount: order.totalAmount,
      platformFeeBps: order.platformFeeBps,
      escrowTxnNo: order.escrowTxnNo
    }
  }

  /** 购买课时包：资金进入第三方托管；expectedUnitPrice 与教师明码单价不符 → 409 价格已变化 */
  createOrder(body: MockOrderBody | undefined): MockParentResponse {
    const create = body ?? {}
    if (typeof create.demandNo !== 'string' || !create.demandNo.trim()) {
      return { status: 422, body: { code: 42200, message: '参数校验失败：demandNo 为必填', data: null } }
    }
    if (typeof create.teacherNo !== 'string' || !create.teacherNo.trim()) {
      return { status: 422, body: { code: 42200, message: '参数校验失败：teacherNo 为必填', data: null } }
    }
    const lessons = create.packageLessons
    if (typeof lessons !== 'number' || !Number.isInteger(lessons) || lessons < 1 || lessons > 200) {
      return { status: 422, body: { code: 42200, message: '参数校验失败：packageLessons 需为 1–200 的整数', data: null } }
    }
    if (!this.demands.some((d) => d.demandNo === create.demandNo)) {
      return { status: 404, body: { code: 40400, message: '需求档案不存在', data: null } }
    }
    const teacher = this.teachers.find((t) => t.teacherNo === create.teacherNo)
    if (!teacher) {
      return { status: 404, body: { code: 40400, message: '教师不存在', data: null } }
    }
    if (
      typeof create.expectedUnitPrice === 'number' &&
      create.expectedUnitPrice !== teacher.unitPrice
    ) {
      return {
        status: 409,
        body: {
          code: 'PRICE_CHANGED',
          message: `价格已变化：教师当前明码单价为 ${teacher.unitPrice} 分/课时，请刷新后重新下单`,
          data: null
        }
      }
    }
    const order: MockOrderRecord = {
      orderNo: this.nextOrderNo(),
      demandNo: create.demandNo,
      teacherNo: create.teacherNo,
      status: 'CREATED',
      packageLessons: lessons,
      unitPrice: teacher.unitPrice,
      totalAmount: lessons * teacher.unitPrice,
      platformFeeBps: PLATFORM_FEE_BPS,
      escrowTxnNo: null,
      createdAt: new Date().toISOString()
    }
    this.orders.push(order)
    return { status: 201, body: { code: 0, message: 'OK', data: this.toOrderPayload(order) } }
  }

  private toLessonPayload(lesson: MockLessonRecord): Lesson {
    return {
      lessonNo: lesson.lessonNo,
      seqNo: lesson.seqNo,
      status: lesson.status,
      scheduledStart: lesson.scheduledStart,
      confirmDeadline: lesson.confirmDeadline,
      noShowParty: null,
      noShowAt: null,
      refundRatioBps: null
    }
  }

  /** 托管入账后自动排课：生成 packageLessons 节 SCHEDULED 课次（seq 1..N，每日 1 节，确认截止 = 上课 +48h） */
  private generateLessons(order: MockOrderRecord): void {
    const nowMs = Date.now()
    for (let seq = 1; seq <= order.packageLessons; seq += 1) {
      const startMs = nowMs + seq * LESSON_INTERVAL_MS
      this.lessons.push({
        lessonNo: this.nextLessonNo(),
        orderNo: order.orderNo,
        seqNo: seq,
        status: 'SCHEDULED',
        scheduledStart: new Date(startMs).toISOString(),
        scheduledEnd: new Date(startMs + LESSON_DURATION_MS).toISOString(),
        confirmDeadline: new Date(startMs + CONFIRM_WINDOW_MS).toISOString(),
        confirmedAt: null
      })
    }
  }

  /** 剩余可消课课时：未排课订单 = packageLessons；已排课按活跃状态课次计数（已消/仲裁/取消不计） */
  private remainingLessonsOf(order: MockOrderRecord, orderLessons: MockLessonRecord[]): number {
    if (orderLessons.length === 0) {
      return order.packageLessons
    }
    return orderLessons.filter((l) => ACTIVE_LESSON_STATUSES.includes(l.status)).length
  }

  /** 查看订单、课次与托管余额（消课进度：已消课 / 待仲裁 / 剩余） */
  getOrder(orderNo: string): MockParentResponse {
    const order = this.orders.find((o) => o.orderNo === orderNo)
    if (!order) {
      return { status: 404, body: { code: 40400, message: '订单不存在', data: null } }
    }
    const orderLessons = this.lessons
      .filter((l) => l.orderNo === orderNo)
      .sort((a, b) => a.seqNo - b.seqNo)
    const data: OrderDetail = {
      ...this.toOrderPayload(order),
      consumedLessons: orderLessons.filter((l) => CONSUMED_LESSON_STATUSES.includes(l.status)).length,
      remainingLessons: this.remainingLessonsOf(order, orderLessons),
      pendingArbitrationLessons: orderLessons.filter((l) => l.status === 'PENDING_ARBITRATION').length,
      lessons: orderLessons.map((l) => this.toLessonPayload(l))
    }
    return { status: 200, body: { code: 0, message: 'OK', data } }
  }

  /**
   * 确认消课（结算唯一触发来源）：
   * - PENDING_CONFIRM → CONFIRMED，202 返回 Lesson，consumed+1、订单转 PARTIALLY_CONSUMED/COMPLETED
   * - 已确认（CONFIRMED/SETTLED）重复确认幂等：返回首次结果（同一 Lesson、状态不变）
   * - 其余状态（未完课 / 待仲裁 / 已取消）→ 409 状态不允许确认
   */
  confirmLesson(orderNo: string, lessonNo: string): MockParentResponse {
    const order = this.orders.find((o) => o.orderNo === orderNo)
    if (!order) {
      return { status: 404, body: { code: 40400, message: '订单不存在', data: null } }
    }
    const lesson = this.lessons.find((l) => l.orderNo === orderNo && l.lessonNo === lessonNo)
    if (!lesson) {
      return { status: 404, body: { code: 40400, message: '课次不存在', data: null } }
    }
    if (CONSUMED_LESSON_STATUSES.includes(lesson.status)) {
      return {
        status: 202,
        body: { code: 0, message: '课次已确认（幂等返回首次结果，状态不变）', data: this.toLessonPayload(lesson) }
      }
    }
    if (lesson.status !== 'PENDING_CONFIRM') {
      return {
        status: 409,
        body: {
          code: 40900,
          message: `课次状态为 ${lesson.status}，不允许确认消课（需教师完课进入待确认后操作）`,
          data: null
        }
      }
    }
    lesson.status = 'CONFIRMED'
    lesson.confirmedAt = new Date().toISOString()
    const orderLessons = this.lessons.filter((l) => l.orderNo === orderNo)
    const remaining = this.remainingLessonsOf(order, orderLessons)
    order.status = remaining === 0 ? 'COMPLETED' : 'PARTIALLY_CONSUMED'
    return {
      status: 202,
      body: { code: 0, message: '确认消课受理，平台 T+1 按消课课时结算给教师', data: this.toLessonPayload(lesson) }
    }
  }

  /**
   * 申请退费（仅未消课部分）：amount = 剩余课时 × 单价，consumed 部分不退。
   * 202 受理（PROCESSING）→ mock 立即置 DONE，订单转 REFUNDED，未消课课次置 CANCELED。
   */
  requestOrderRefund(orderNo: string, body: MockOrderRefundBody | undefined): MockParentResponse {
    const order = this.orders.find((o) => o.orderNo === orderNo)
    if (!order) {
      return { status: 404, body: { code: 40400, message: '订单不存在', data: null } }
    }
    if (!body || !REFUND_REASON_CODES.includes(body.reasonCode as RefundReasonCode)) {
      return {
        status: 422,
        body: { code: 42200, message: '参数校验失败：reasonCode 取值需为 SWITCH_TEACHER/SCHEDULE_CONFLICT/EFFECT/OTHER', data: null }
      }
    }
    if (order.status === 'REFUNDED') {
      return { status: 409, body: { code: 40900, message: '订单已退款，不可重复申请', data: null } }
    }
    const orderLessons = this.lessons.filter((l) => l.orderNo === orderNo)
    const remaining = this.remainingLessonsOf(order, orderLessons)
    if (remaining === 0) {
      return { status: 409, body: { code: 40900, message: '无可退课时：已消课部分不退', data: null } }
    }
    const amount = remaining * order.unitPrice
    const refundNo = this.nextRefundNo()
    const record: MockRefundRecord = {
      refundNo,
      orderNo,
      amount,
      status: 'PROCESSING',
      expectedArrivalDays: REFUND_ARRIVAL_DAYS
    }
    this.refunds.push(record)
    record.status = 'DONE' // mock 立即到账完成（真实端 3 个工作日内原路退回）
    order.status = 'REFUNDED'
    for (const lesson of orderLessons) {
      if (ACTIVE_LESSON_STATUSES.includes(lesson.status)) {
        lesson.status = 'CANCELED'
      }
    }
    const data: Refund = {
      refundNo,
      amount,
      status: 'PROCESSING',
      expectedArrivalDays: REFUND_ARRIVAL_DAYS
    }
    return { status: 202, body: { code: 0, message: '退款受理（仅未消课部分）', data } }
  }

  /**
   * dev 开关：模拟教师完课（真实端走 POST /v1/teacher/lessons/{lessonNo}/finish）。
   * SCHEDULED → PENDING_CONFIRM，进入家长确认窗口；teacherNo 用于校验课次归属（传 null 跳过）。
   */
  finishLesson(teacherNo: string | null, lessonNo: string): MockParentResponse {
    const lesson = this.lessons.find((l) => l.lessonNo === lessonNo)
    if (!lesson) {
      return { status: 404, body: { code: 40400, message: '课次不存在', data: null } }
    }
    const order = this.orders.find((o) => o.orderNo === lesson.orderNo)
    if (teacherNo !== null && (!order || order.teacherNo !== teacherNo)) {
      return { status: 404, body: { code: 40400, message: '课次不存在或不属于该教师', data: null } }
    }
    if (lesson.status !== 'SCHEDULED') {
      return {
        status: 409,
        body: { code: 40900, message: `课次状态为 ${lesson.status}，不允许提交完课`, data: null }
      }
    }
    lesson.status = 'PENDING_CONFIRM'
    return {
      status: 202,
      body: { code: 0, message: '完课已提交，待家长确认消课（48 小时未确认转仲裁）', data: this.toTeacherLessonPayload(lesson) }
    }
  }

  /** 教师视角课次 payload：学生昵称 + 未成年人脱敏（不返回真实姓名、学校与精确地址） */
  private toTeacherLessonPayload(lesson: MockLessonRecord): TeacherLesson {
    const order = this.orders.find((o) => o.orderNo === lesson.orderNo)
    const demand = order ? this.demands.find((d) => d.demandNo === order.demandNo) : undefined
    return {
      lessonNo: lesson.lessonNo,
      orderNo: lesson.orderNo,
      status: lesson.status,
      scheduledStart: lesson.scheduledStart,
      scheduledEnd: lesson.scheduledEnd,
      mode: demand?.mode === 'OFFLINE' ? 'OFFLINE' : 'ONLINE',
      studentNickname: demand?.studentNo ?? '',
      studentMinorFlag: demand?.minorFlag ?? false,
      maskedFields: demand?.minorFlag ? ['studentRealName'] : [],
      confirmDeadline: lesson.confirmDeadline,
      noShowParty: null,
      noShowAt: null,
      refundRatioBps: null
    }
  }

  /** GET /v1/teacher/lessons：教师课次列表（mock 未绑定 token 与教师，返回全部课次按上课时间排序） */
  listTeacherLessons(): MockParentResponse {
    const data: TeacherLesson[] = [...this.lessons]
      .sort((a, b) => a.scheduledStart.localeCompare(b.scheduledStart) || a.seqNo - b.seqNo)
      .map((l) => this.toTeacherLessonPayload(l))
    return { status: 200, body: { code: 0, message: 'OK', data } }
  }

  /**
   * GET /v1/teacher/earnings：收入明细台账。按已 CONFIRMED/SETTLED 课次生成行：
   * gross=订单单价、platformFee=单价×平台费率(bps)、net=差额、settledAt=家长确认时间。
   */
  listEarnings(): MockParentResponse {
    const settledLessons = this.lessons
      .filter((l) => CONSUMED_LESSON_STATUSES.includes(l.status))
      .sort((a, b) => (a.confirmedAt ?? '').localeCompare(b.confirmedAt ?? ''))
    const items = settledLessons.map((lesson) => {
      const order = this.orders.find((o) => o.orderNo === lesson.orderNo)
      const grossAmount = order?.unitPrice ?? 0
      const platformFee = Math.round((grossAmount * PLATFORM_FEE_BPS) / 10000)
      const netAmount = grossAmount - platformFee
      return {
        ledgerNo: `LG${lesson.lessonNo.slice(1)}`,
        lessonNo: lesson.lessonNo,
        grossAmount,
        platformFee,
        netAmount,
        settledAt: lesson.confirmedAt ?? lesson.scheduledStart
      }
    })
    const data: EarningsPage = {
      items,
      periodNetTotal: items.reduce((sum, item) => sum + item.netAmount, 0)
    }
    return { status: 200, body: { code: 0, message: 'OK', data } }
  }

  /**
   * dev 开关：模拟「支付成功 → 托管入账回调」（真实端由后端支付回调触发）。
   * CREATED 订单 → IN_ESCROW + escrowTxnNo；课时费进入第三方托管账户，按消课确认 T+1 结算给教师。
   */
  simulateEscrowDeposit(orderNo: string): MockParentResponse {
    const order = this.orders.find((o) => o.orderNo === orderNo)
    if (!order) {
      return { status: 404, body: { code: 40400, message: '订单不存在', data: null } }
    }
    if (order.status !== 'CREATED') {
      return { status: 409, body: { code: 40900, message: `订单状态为 ${order.status}，不支持托管入账`, data: null } }
    }
    order.status = 'IN_ESCROW'
    order.escrowTxnNo = this.nextEscrowTxnNo()
    this.generateLessons(order) // 支付入托管后自动排课（真实端由排课服务生成）
    return { status: 200, body: { code: 0, message: '托管入账成功', data: this.toOrderPayload(order) } }
  }

  issueDevToken(body: { username?: string; role?: string } | undefined): MockParentResponse {
    this.tokenSeq += 1
    const username = body?.username?.trim() || 'guardian-dev'
    const data: DevTokenResponse = {
      token: `dev-token-${username}-${this.tokenSeq}`,
      accountNo: `ACC${String(this.tokenSeq).padStart(6, '0')}`,
      role: body?.role || 'GUARDIAN'
    }
    return { status: 200, body: { code: 0, message: 'OK', data } }
  }

  /** 教师开启/关闭行程共享（T083），返回家长端可见的预计到达时间 */
  setTripShare(lessonNo: string, enabled: boolean): MockParentResponse {
    const lesson = this.lessons.find((l) => l.lessonNo === lessonNo)
    if (!lesson) {
      return { status: 404, body: { code: 40400, message: '课次不存在', data: null } }
    }
    const etaMinutes = 15
    const updatedAt = new Date().toISOString()
    this.tripShare.set(lessonNo, { enabled, etaMinutes, updatedAt })
    return {
      status: 200,
      body: {
        code: 0,
        message: 'OK',
        data: { lessonNo, tripShared: enabled, etaMinutes: enabled ? etaMinutes : null, updatedAt }
      }
    }
  }

  /** 家长端查看行程共享与预计到达时间（T083） */
  getTripStatus(lessonNo: string): MockParentResponse {
    const lesson = this.lessons.find((l) => l.lessonNo === lessonNo)
    if (!lesson) {
      return { status: 404, body: { code: 40400, message: '课次不存在', data: null } }
    }
    const share = this.tripShare.get(lessonNo)
    return {
      status: 200,
      body: {
        code: 0,
        message: 'OK',
        data: {
          lessonNo,
          tripShared: share?.enabled ?? false,
          etaMinutes: share?.enabled ? share.etaMinutes : null,
          updatedAt: share?.updatedAt ?? null
        }
      }
    }
  }

  /** 到课打卡（T083 mock）：首访未开启行程共享 → 409 */
  checkinLesson(lessonNo: string, body: { latitude?: number; longitude?: number; firstVisit?: boolean } | undefined): MockParentResponse {
    const lesson = this.lessons.find((l) => l.lessonNo === lessonNo)
    if (!lesson) {
      return { status: 404, body: { code: 40400, message: '课次不存在', data: null } }
    }
    if (typeof body?.latitude !== 'number' || typeof body?.longitude !== 'number') {
      return { status: 422, body: { code: 42200, message: '参数校验失败：缺少经纬度', data: null } }
    }
    if (body.firstVisit && !(this.tripShare.get(lessonNo)?.enabled ?? false)) {
      return { status: 409, body: { code: 'TRIP_SHARE_REQUIRED', message: '首访未开启行程共享，打卡被拒', data: null } }
    }
    return {
      status: 200,
      body: { code: 0, message: 'OK', data: { checkinAt: new Date().toISOString(), distanceMeters: 0, withinRadius: true } }
    }
  }

  /** 一键求助（T083 mock）：5 分钟内重复触发合并为同一单号 */
  triggerSos(lessonNo: string, body: { latitude?: number; longitude?: number } | undefined): MockParentResponse {
    const lesson = this.lessons.find((l) => l.lessonNo === lessonNo)
    if (!lesson) {
      return { status: 404, body: { code: 40400, message: '课次不存在', data: null } }
    }
    if (typeof body?.latitude !== 'number' || typeof body?.longitude !== 'number') {
      return { status: 422, body: { code: 42200, message: '参数校验失败：缺少经纬度', data: null } }
    }
    const now = Date.now()
    const existing = this.sosRecords.get(lessonNo)
    if (existing && now - existing.triggeredAtMs < 5 * 60 * 1000) {
      return {
        status: 202,
        body: {
          code: 0,
          message: 'OK',
          data: {
            sosNo: existing.sosNo,
            triggeredAt: existing.triggeredAt,
            notifiedGuardian: true,
            notifiedOps: true
          }
        }
      }
    }
    this.sosSeq += 1
    const record = {
      sosNo: `SOS2026${String(this.sosSeq).padStart(6, '0')}`,
      triggeredAt: new Date(now).toISOString(),
      triggeredAtMs: now
    }
    this.sosRecords.set(lessonNo, record)
    return {
      status: 202,
      body: {
        code: 0,
        message: 'OK',
        data: {
          sosNo: record.sosNo,
          triggeredAt: record.triggeredAt,
          notifiedGuardian: true,
          notifiedOps: true
        }
      }
    }
  }

  /** 统一入口：按 method+path 分发（path 为契约原始路径，如 /v1/demands） */
  handle(method: string, path: string, body?: unknown): MockParentResponse {
    if (method === 'POST' && path === '/v1/auth/token') {
      return this.issueDevToken(body as { username?: string; role?: string } | undefined)
    }
    if (method === 'POST' && path === '/v1/demands') {
      return this.createDemand(body as DemandCreate | undefined)
    }
    if (method === 'GET' && path === '/v1/demands') {
      return this.listDemands()
    }
    const demandMatch = /^\/v1\/demands\/([^/]+)$/.exec(path)
    if (method === 'PUT' && demandMatch) {
      return this.updateDemand(decodeURIComponent(demandMatch[1]), body as DemandCreate | undefined)
    }
    if (method === 'POST' && path === '/v1/matches') {
      return this.createMatch(body as MatchMockBody | undefined)
    }
    const explainMatch = /^\/v1\/matches\/([^/]+)\/teachers\/([^/]+)\/explain$/.exec(path)
    if (method === 'POST' && explainMatch) {
      return this.explain(decodeURIComponent(explainMatch[1]), decodeURIComponent(explainMatch[2]))
    }
    if (method === 'POST' && path === '/v1/trials') {
      return this.bookTrial(body as MockTrialBooking | undefined)
    }
    const reviewMatch = /^\/v1\/trials\/([^/]+)\/reviews$/.exec(path)
    if (method === 'POST' && reviewMatch) {
      return this.reviewTrial(decodeURIComponent(reviewMatch[1]), body as MockReviewBody | undefined)
    }
    const trialRefundMatch = /^\/v1\/trials\/([^/]+)\/refund$/.exec(path)
    if (method === 'POST' && trialRefundMatch) {
      return this.refundTrial(decodeURIComponent(trialRefundMatch[1]))
    }
    if (method === 'POST' && path === '/v1/orders') {
      return this.createOrder(body as MockOrderBody | undefined)
    }
    const orderMatch = /^\/v1\/orders\/([^/]+)$/.exec(path)
    if (method === 'GET' && orderMatch) {
      return this.getOrder(decodeURIComponent(orderMatch[1]))
    }
    const lessonConfirmMatch = /^\/v1\/orders\/([^/]+)\/lessons\/([^/]+)\/confirm$/.exec(path)
    if (method === 'POST' && lessonConfirmMatch) {
      return this.confirmLesson(decodeURIComponent(lessonConfirmMatch[1]), decodeURIComponent(lessonConfirmMatch[2]))
    }
    const orderRefundMatch = /^\/v1\/orders\/([^/]+)\/refunds$/.exec(path)
    if (method === 'POST' && orderRefundMatch) {
      return this.requestOrderRefund(decodeURIComponent(orderRefundMatch[1]), body as MockOrderRefundBody | undefined)
    }
    const tripMatch = /^\/v1\/parent\/lessons\/([^/]+)\/trip$/.exec(path)
    if (method === 'GET' && tripMatch) {
      return this.getTripStatus(decodeURIComponent(tripMatch[1]))
    }
    // 教师侧读接口（/v1/teacher/lessons、/v1/teacher/earnings）：数据在本端，供冒烟脚本直连与教师端 mock 委托
    if (method === 'GET' && path === '/v1/teacher/lessons') {
      return this.listTeacherLessons()
    }
    if (method === 'GET' && path === '/v1/teacher/earnings') {
      return this.listEarnings()
    }
    return { status: 404, body: { code: 40400, message: `mock 未实现: ${method} ${path}`, data: null } }
  }

  snapshot(): MockParentSnapshot {
    return {
      teachers: this.teachers.map((t) => ({ ...t, availableSlots: t.availableSlots.map((s) => ({ ...s })), styleTags: [...t.styleTags], subjectCodes: [...t.subjectCodes] })),
      demands: this.demands.map((d) => ({ ...d, timeSlots: d.timeSlots.map((s) => ({ ...s })) })),
      matches: this.matches.map((m) => ({ ...m, candidates: m.candidates.map((c) => ({ ...c, reasons: c.reasons.map((r) => ({ ...r })) })) })),
      trials: this.trials.map((t) => ({ ...t, reviews: t.reviews.map((r) => ({ ...r })) })),
      orders: this.orders.map((o) => ({ ...o })),
      lessons: this.lessons.map((l) => ({ ...l })),
      refunds: this.refunds.map((r) => ({ ...r }))
    }
  }

  /** dev 开关：激活停用状态的教师（恢复进入候选池） */
  approveTeacher(teacherNo: string): void {
    const teacher = this.teachers.find((t) => t.teacherNo === teacherNo)
    if (teacher) {
      teacher.status = 'ACTIVE'
    }
  }

  /** dev 开关：清空需求、匹配、试课、订单、课次与退款，恢复预置教师 */
  reset(): void {
    this.teachers = INITIAL_TEACHERS.map((t) => ({ ...t, availableSlots: t.availableSlots.map((s) => ({ ...s })), styleTags: [...t.styleTags], subjectCodes: [...t.subjectCodes] }))
    this.demands = []
    this.matches = []
    this.trials = []
    this.orders = []
    this.lessons = []
    this.refunds = []
    this.tripShare = new Map()
    this.sosRecords = new Map()
    this.sosSeq = 0
    this.demandSeq = 0
    this.matchSeq = 0
    this.trialSeq = 0
    this.reviewSeq = 0
    this.refundSeq = 0
    this.orderSeq = 0
    this.escrowSeq = 0
    this.lessonSeq = 0
  }
}

const mockBackend = new MockParentBackend()

export function handleMockRequest(method: string, path: string, body?: unknown): MockParentResponse {
  return mockBackend.handle(method, path, body)
}

/** dev 开关：激活停用教师 */
export function mockApproveTeacher(teacherNo: string): void {
  mockBackend.approveTeacher(teacherNo)
}

/** dev 开关：模拟支付成功后的托管入账回调（真实端由后端支付回调触发） */
export function mockSimulateEscrowDeposit(orderNo: string): MockParentResponse {
  return mockBackend.simulateEscrowDeposit(orderNo)
}

/**
 * dev 开关：模拟教师完课（SCHEDULED → PENDING_CONFIRM），供页面调试按钮与冒烟脚本使用；
 * teacherNo 用于课次归属校验，传 null 跳过（教师端 mock 委托场景）。
 */
export function mockFinishLesson(teacherNo: string | null, lessonNo: string): MockParentResponse {
  return mockBackend.finishLesson(teacherNo, lessonNo)
}

/**
 * 教师端课次与收入域分发：GET /v1/teacher/lessons、/v1/teacher/earnings 与
 * POST /v1/teacher/lessons/{lessonNo}/finish（数据在家长端 mock 的订单/课次内存态）。
 * 命中返回响应，未命中返回 null（由 mockTeacherBackend 委托调用，应用内共享同一单例）。
 */
export function handleLessonDomainRequest(
  method: string,
  path: string,
  body?: unknown
): MockParentResponse | null {
  if (method === 'GET' && path === '/v1/teacher/lessons') {
    return mockBackend.listTeacherLessons()
  }
  if (method === 'GET' && path === '/v1/teacher/earnings') {
    return mockBackend.listEarnings()
  }
  const finishMatch = /^\/v1\/teacher\/lessons\/([^/]+)\/finish$/.exec(path)
  if (method === 'POST' && finishMatch) {
    return mockBackend.finishLesson(null, decodeURIComponent(finishMatch[1]))
  }
  const checkinMatch = /^\/v1\/teacher\/lessons\/([^/]+)\/checkin$/.exec(path)
  if (method === 'POST' && checkinMatch) {
    return mockBackend.checkinLesson(decodeURIComponent(checkinMatch[1]),
      body as { latitude?: number; longitude?: number; firstVisit?: boolean } | undefined)
  }
  if (method === 'POST' && path === '/v1/teacher/safety/sos') {
    return mockBackend.triggerSos((body as { lessonNo?: string } | undefined)?.lessonNo ?? '',
      body as { latitude?: number; longitude?: number } | undefined)
  }
  if (method === 'POST' && path === '/v1/teacher/safety/trip-share') {
    const share = body as { lessonNo?: string; enabled?: boolean } | undefined
    return mockBackend.setTripShare(share?.lessonNo ?? '', share?.enabled === true)
  }
  return null
}

/** dev 开关：重置家长端 mock（需求/匹配清空、教师恢复预置状态） */
export function mockResetParent(): void {
  mockBackend.reset()
}

/** 供测试 / 页面调试读取当前内存状态 */
export function mockParentSnapshot(): MockParentSnapshot {
  return mockBackend.snapshot()
}
