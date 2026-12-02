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
 * - dev 开关：approveTeacher（激活停用教师）/ reset（恢复预置数据）
 */
import type { components } from './generated/parent'
import { ALL_WEEK_WIDE } from '../../modules/parent/matching/relax'

type DemandCreate = components['schemas']['DemandCreate']
type Demand = components['schemas']['Demand']
type Candidate = components['schemas']['Candidate']
type MatchReason = components['schemas']['MatchReason']
type MatchResponse = components['schemas']['MatchResponse']
type Explanation = components['schemas']['Explanation']
type RelaxableCondition = components['schemas']['RelaxableCondition']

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

export interface MockParentSnapshot {
  teachers: MockTeacher[]
  demands: MockDemand[]
  matches: MockMatchSnapshot[]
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
  BIOLOGY: '生物'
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
  private demandSeq = 0
  private matchSeq = 0
  private tokenSeq = 0

  private nextDemandNo(): string {
    this.demandSeq += 1
    return `D2026${String(this.demandSeq).padStart(6, '0')}`
  }

  private nextMatchNo(): string {
    this.matchSeq += 1
    return `M2026${String(this.matchSeq).padStart(6, '0')}`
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

  /** 统一入口：按 method+path 分发（path 为契约原始路径，如 /v1/demands） */
  handle(method: string, path: string, body?: unknown): MockParentResponse {
    if (method === 'POST' && path === '/v1/auth/token') {
      return this.issueDevToken(body as { username?: string; role?: string } | undefined)
    }
    if (method === 'POST' && path === '/v1/demands') {
      return this.createDemand(body as DemandCreate | undefined)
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
    return { status: 404, body: { code: 40400, message: `mock 未实现: ${method} ${path}`, data: null } }
  }

  snapshot(): MockParentSnapshot {
    return {
      teachers: this.teachers.map((t) => ({ ...t, availableSlots: t.availableSlots.map((s) => ({ ...s })), styleTags: [...t.styleTags], subjectCodes: [...t.subjectCodes] })),
      demands: this.demands.map((d) => ({ ...d, timeSlots: d.timeSlots.map((s) => ({ ...s })) })),
      matches: this.matches.map((m) => ({ ...m, candidates: m.candidates.map((c) => ({ ...c, reasons: c.reasons.map((r) => ({ ...r })) })) }))
    }
  }

  /** dev 开关：激活停用状态的教师（恢复进入候选池） */
  approveTeacher(teacherNo: string): void {
    const teacher = this.teachers.find((t) => t.teacherNo === teacherNo)
    if (teacher) {
      teacher.status = 'ACTIVE'
    }
  }

  /** dev 开关：清空需求与匹配快照，恢复预置教师 */
  reset(): void {
    this.teachers = INITIAL_TEACHERS.map((t) => ({ ...t, availableSlots: t.availableSlots.map((s) => ({ ...s })), styleTags: [...t.styleTags], subjectCodes: [...t.subjectCodes] }))
    this.demands = []
    this.matches = []
    this.demandSeq = 0
    this.matchSeq = 0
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

/** dev 开关：重置家长端 mock（需求/匹配清空、教师恢复预置状态） */
export function mockResetParent(): void {
  mockBackend.reset()
}

/** 供测试 / 页面调试读取当前内存状态 */
export function mockParentSnapshot(): MockParentSnapshot {
  return mockBackend.snapshot()
}
