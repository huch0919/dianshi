/**
 * 类型化 API 集合（tasks.md T027 的骨架版本，本任务只建文件与签名，页面任务后续填充其余业务接口）。
 *
 * 权威来源：specs/002-mobile-app-spec/contracts/mobile-api.yaml（字段名逐字对齐）；
 * 既有家长/教师业务端点完全复用 001 基线契约，移动端不新增、不放宽、不改语义（FR-120）。
 * T072 用 openapi-typescript 生成 `src/api/types/` 后，可整体替换本文件的手写类型。
 *
 * 注意：金额一律为整数「分」；写操作 MUST 携带 Idempotency-Key（core/http.ts 自动注入，
 * 页面重试请复用同一个键，因此各写函数都留了可选的 idemKey 形参）。
 */
import Taro from '@tarojs/taro'
import {
  apiDelete,
  apiGet,
  apiPost,
  apiPut,
  ApiError,
  ErrorCode,
  NETWORK_RETRYABLE_MESSAGE,
  SESSION_EXPIRED_MESSAGE,
  type RequestOptions,
} from '../core/http'
import { API_BASE_URL, REQUEST_TIMEOUT_MS } from '../core/config'
import { getToken } from '../core/storage'
import { newIdempotencyKey } from '../core/uuid'

/* ------------------------------------------------------------------ */
/* 组件类型（mobile-api.yaml → components/schemas）                    */
/* ------------------------------------------------------------------ */

/** 账号角色：决定移动端进入家长还是教师界面（契约 WechatLoginResult.role） */
export type AccountRole = 'GUARDIAN' | 'TEACHER'

/**
 * POST /v1/auth/wechat/login、POST /v1/auth/wechat/bind 的响应（契约 WechatLoginResult）。
 * bound=false 时客户端进入手机号授权绑定流程（FR-101/FR-103）。
 */
export interface WechatLoginResult {
  /** 该 openid 是否已绑定平台账号 */
  bound: boolean
  /** 已绑定/绑定成功时签发的标准 JWT（复用服务端 JwtTokenService） */
  token?: string
  accountId?: number
  accountNo?: string
  role?: AccountRole
  /** FR-121：本次是否自动开通了新的家长账号 */
  newAccount?: boolean
  bindingNo?: string
}

/**
 * 409 绑定冲突原因（契约 BindConflict.reason 枚举）。
 * 三种文案在前端分流见 core/auth.ts 的 describeBindConflict。
 */
export type BindConflictReason = 'OPENID_ALREADY_BOUND' | 'PHONE_IS_TEACHER' | 'PHONE_SECONDARY_ISSUE'

/** 绑定状态：解绑后旧记录置 UNBOUND 保留历史（契约 WechatBindingView.status 仅 ACTIVE） */
export type BindingStatus = 'ACTIVE' | 'UNBOUND'

/** GET /v1/account/wechat-binding 的响应（契约 WechatBindingView） */
export interface WechatBindingView {
  bindingNo?: string
  role?: AccountRole
  /** 脱敏手机号（如 138****8000），仅用于展示 */
  maskedPhone?: string
  boundAt?: string
  status?: BindingStatus
}

/** DELETE /v1/account/wechat-binding 的响应 */
export interface UnbindResult {
  bindingNo?: string
  status?: BindingStatus
  unboundAt?: string
}

/** 订阅事件类型白名单（契约 SubscribeEventType，与运营文案一一对应） */
export type SubscribeEventType = 'LESSON_REMINDER' | 'CONFIRM_LESSON_NUDGE' | 'VERIFY_RESULT' | 'REFUND_PROGRESS'

/** 票据状态（契约 SubscribeGrantView.status） */
export type SubscribeGrantStatus = 'PENDING' | 'SENT' | 'FAILED' | 'EXPIRED'

/** POST /v1/notify/subscriptions 请求体（契约 SubscribeGrantCreate；模板 ID MUST NOT 由客户端传入） */
export interface SubscribeGrantCreate {
  eventType: SubscribeEventType
  /** 业务引用（lessonNo/orderNo 等），用于去重与溯源 */
  bizRef?: string
}

/** 订阅票据视图（契约 SubscribeGrantView） */
export interface SubscribeGrantView {
  grantNo?: string
  eventType?: SubscribeEventType
  status?: SubscribeGrantStatus
  bizRef?: string | null
  sentAt?: string | null
  createdAt?: string
}

/** GET /v1/notify/subscriptions 的响应 */
export interface SubscribeGrantList {
  items?: SubscribeGrantView[]
}

/** 位置点类型（契约 TripPointType：仅节点式，无持续后台轨迹） */
export type TripPointType = 'DEPART' | 'ARRIVE' | 'MANUAL'

/** 位置点来源（契约 TripPointView.source） */
export type TripPointSource = 'DEVICE' | 'MANUAL_CONFIRM'

/** POST /v1/teacher/lessons/{lessonNo}/trip-points 请求体（契约 TripPointCreate） */
export interface TripPointCreate {
  pointType: TripPointType
  /** WGS-84，与 safety_event 同精度口径 */
  latitude: number
  /** WGS-84 */
  longitude: number
  /** 定位精度（米） */
  accuracyM?: number | null
  /** 来源，缺省 DEVICE（手动确认到课走 checkin-manual，不写位置点） */
  source?: TripPointSource
  /** 客户端采集时间，MUST 落在课次预约时段 ±2h 内 */
  recordedAt: string
}

/** 位置点视图（契约 TripPointView） */
export interface TripPointView {
  pointNo?: string
  pointType?: TripPointType
  latitude?: number
  longitude?: number
  source?: TripPointSource
  recordedAt?: string
}

/**
 * GET /v1/parent/lessons/{lessonNo}/trip 的响应（契约 TripStatus）。
 * 字段与 frontend/src/shared/api/parentApi.ts 的 TripStatus 对齐（tripShared/etaMinutes/updatedAt），
 * Web 端零改动；updatedAt 在服务端契约里必填，前端保持必填以便与 Web 兼容读取。
 */
export interface TripStatus {
  lessonNo: string
  /** 行程共享开关 */
  tripShared: boolean
  /** 预计到达分钟数（沿用基线 ETA） */
  etaMinutes?: number | null
  /** 最近一个位置点；无位置点时整体为 null，前端显示「教师尚未开始行程」 */
  lastPoint?: TripPointView | null
  updatedAt?: string | null
}

/** POST /v1/teacher/safety/trip-share 的响应（与 Web teacherApi.setTripShare 一致） */
export type TripShareResult = Pick<TripStatus, 'lessonNo' | 'tripShared' | 'etaMinutes'>

/** POST /v1/teacher/lessons/{lessonNo}/checkin-manual 的响应（契约 ManualCheckinResult） */
export interface ManualCheckinResult {
  checkinNo?: string
  checkedInAt?: string
  /** 显式标记无定位来源，不伪装为有定位打卡 */
  source?: 'MANUAL_CONFIRM'
  /** 固定 false */
  located?: boolean
}

/** POST /v1/orders/{orderNo}/wechat-pay-params 的响应（契约 WechatPayParams；R1 闸门默认关闭） */
export interface WechatPayParams {
  orderNo?: string
  timeStamp?: string
  nonceStr?: string
  package?: string
  signType?: 'RSA' | 'MD5' | 'HMAC-SHA256'
  paySign?: string
  /** 托管方代收流水号，与订单 1:1 对账 */
  escrowTxnNo?: string
}

/* ------------------------------------------------------------------ */
/* 微信认证与绑定（tag: wechat-auth）                                   */
/* ------------------------------------------------------------------ */

/**
 * POST /v1/auth/wechat/login：wx.login() 的 code 换登录态。
 * 契约未声明 Idempotency-Key（登录为读语义、可安全重放），故关闭自动注入。
 * silent：由 auth.ts 自己呈现失败文案，避免与绑定引导弹两次 Toast。
 */
export function wechatLogin(code: string, opts?: RequestOptions): Promise<WechatLoginResult> {
  return apiPost<WechatLoginResult>('/v1/auth/wechat/login', { code }, { omitIdempotencyKey: true, silent: true, ...opts })
}

/**
 * POST /v1/auth/wechat/bind：手机号授权后绑定平台账号（FR-102/FR-121）。
 * 幂等键必填；冲突返回 409 + reason，由调用方分流（见 core/auth.ts）。
 */
export function wechatBind(code: string, phoneCode: string, idemKey?: string): Promise<WechatLoginResult> {
  return apiPost<WechatLoginResult>('/v1/auth/wechat/bind', { code, phoneCode }, { idempotencyKey: idemKey, silent: true })
}

/** GET /v1/account/wechat-binding：查当前账号 ACTIVE 绑定；无绑定返回 404（40400） */
export function getBinding(opts?: RequestOptions): Promise<WechatBindingView> {
  return apiGet<WechatBindingView>('/v1/account/wechat-binding', { silent: true, ...opts })
}

/** DELETE /v1/account/wechat-binding：解绑（页面二次确认后调用，服务端保留历史） */
export function unbind(idemKey?: string): Promise<UnbindResult> {
  return apiDelete<UnbindResult>('/v1/account/wechat-binding', { idempotencyKey: idemKey })
}

/* ------------------------------------------------------------------ */
/* 订阅消息票据（tag: notify）                                          */
/* ------------------------------------------------------------------ */

/** POST /v1/notify/subscriptions：登记一次性订阅授权票据（FR-114） */
export function registerSubscription(eventType: SubscribeEventType, bizRef?: string, idemKey?: string): Promise<SubscribeGrantView> {
  const body: SubscribeGrantCreate = bizRef ? { eventType, bizRef } : { eventType }
  return apiPost<SubscribeGrantView>('/v1/notify/subscriptions', body, { idempotencyKey: idemKey, silent: true })
}

/** GET /v1/notify/subscriptions：本人票据与下发记录（应用内兜底查看，FR-115） */
export function listSubscriptions(eventType?: SubscribeEventType, opts?: RequestOptions): Promise<SubscribeGrantList> {
  return apiGet<SubscribeGrantList>('/v1/notify/subscriptions', { query: { eventType }, ...opts })
}

/* ------------------------------------------------------------------ */
/* 行程与安全（tag: trip / checkin）                                    */
/* ------------------------------------------------------------------ */

/** POST /v1/teacher/safety/trip-share：开启/关闭某课次行程共享（FR-117） */
export function setTripShare(lessonNo: string, enabled: boolean, idemKey?: string): Promise<TripShareResult> {
  return apiPost<TripShareResult>('/v1/teacher/safety/trip-share', { lessonNo, enabled }, { idempotencyKey: idemKey })
}

/** POST /v1/teacher/lessons/{lessonNo}/trip-points：上报节点式位置点 */
export function recordTripPoint(lessonNo: string, body: TripPointCreate, idemKey?: string): Promise<TripPointView> {
  return apiPost<TripPointView>(`/v1/teacher/lessons/${encodeURIComponent(lessonNo)}/trip-points`, body, { idempotencyKey: idemKey })
}

/** GET /v1/parent/lessons/{lessonNo}/trip：家长查看课次行程（FR-117/FR-119） */
export function getParentTrip(lessonNo: string, opts?: RequestOptions): Promise<TripStatus> {
  return apiGet<TripStatus>(`/v1/parent/lessons/${encodeURIComponent(lessonNo)}/trip`, opts)
}

/** POST /v1/teacher/lessons/{lessonNo}/checkin-manual：无定位手动确认到课（FR-112 降级） */
export function manualCheckin(lessonNo: string, idemKey?: string): Promise<ManualCheckinResult> {
  return apiPost<ManualCheckinResult>(`/v1/teacher/lessons/${encodeURIComponent(lessonNo)}/checkin-manual`, undefined, {
    idempotencyKey: idemKey,
  })
}

/* ------------------------------------------------------------------ */
/* 一键求助（FR-118：家长与教师各一条路径，坐标可选）                    */
/* ------------------------------------------------------------------ */

/** 求助受理结果（后端 SosRecord；定位被拒时仍受理，摘要标记无定位来源） */
export interface SosRecord {
  sosNo?: string
  triggeredAt?: string
  /** 是否已通知家长（教师求助时为 true） */
  notifiedGuardian?: boolean
  /** 是否已通知运营（两角色求助都必须为 true） */
  notifiedOps?: boolean
}

/**
 * POST /v1/teacher/safety/sos 或 POST /v1/parent/safety/sos：一键求助。
 * 坐标可为空（用户拒绝定位），服务端仍立即入运营队列。
 */
export function triggerSos(
  lessonNo: string,
  role: AccountRole,
  location?: { latitude: number; longitude: number } | null,
  idemKey?: string
): Promise<SosRecord> {
  const path = role === 'TEACHER' ? '/v1/teacher/safety/sos' : '/v1/parent/safety/sos'
  const body = location
    ? { lessonNo, latitude: location.latitude, longitude: location.longitude }
    : { lessonNo }
  return apiPost<SosRecord>(path, body, { idempotencyKey: idemKey })
}

/* ------------------------------------------------------------------ */
/* 微信支付入托管（tag: escrow-pay · R1 闸门，默认关闭）                 */
/* ------------------------------------------------------------------ */

/**
 * POST /v1/orders/{orderNo}/wechat-pay-params：取得小程序 requestPayment 参数。
 * 服务端受 `dianshi.wechat.pay.enabled` 保护，默认 503 关闭；R1 验证通过前页面入口保持置灰。
 */
export function getWechatPayParams(orderNo: string, idemKey?: string): Promise<WechatPayParams> {
  return apiPost<WechatPayParams>(`/v1/orders/${encodeURIComponent(orderNo)}/wechat-pay-params`, undefined, {
    idempotencyKey: idemKey,
  })
}

/* ------------------------------------------------------------------ */
/* 家长端基线业务（T027：字段逐字对齐 001 契约与 Web 端 parentApi.ts）   */
/* 路径全部来自 frontend/src/shared/api/parentApi.ts，移动端不新增端点。 */
/* ------------------------------------------------------------------ */

/** 学段（契约 DemandCreate.gradeBand） */
export type GradeBand = 'PRIMARY' | 'JUNIOR' | 'SENIOR' | 'ADULT'

/** 需求档案授课模式（契约 DemandCreate.mode） */
export type DemandMode = 'ONLINE' | 'OFFLINE' | 'EITHER'

/** 试课/正式课授课模式（契约 LessonMode，仅线上或线下） */
export type LessonMode = 'ONLINE' | 'OFFLINE'

/** 监护人授权渠道（契约 DemandCreate.guardianConsent.channel） */
export type GuardianConsentChannel = 'APP' | 'WEB' | 'OFFLINE'

/** 可上课时段（契约 timeSlots 内联结构） */
export interface TimeSlot {
  dayOfWeek?: number
  startTime?: string
  endTime?: string
}

/**
 * 监护人单独授权（契约 DemandCreate.guardianConsent）。
 * minorFlag=true 时必填且 confirmed 必须为 true，否则服务端返回 42200。
 */
export interface GuardianConsent {
  confirmed: boolean
  policyVersion: string
  channel?: GuardianConsentChannel
}

/** POST /v1/demands、PUT /v1/demands/{demandNo} 的请求体（契约 DemandCreate） */
export interface DemandCreate {
  /** 学生昵称（不采集真实姓名） */
  studentNo: string
  gradeBand: GradeBand
  guardianConsent?: GuardianConsent
  weakSubjects: string[]
  personalityTags: string[]
  learningGoal: string
  /** 单课时预算下限（分） */
  budgetMin: number
  /** 单课时预算上限（分） */
  budgetMax: number
  timeSlots: TimeSlot[]
  mode: DemandMode
  /** 线下地点提示（真实地址不落业务库） */
  locationHint?: string
}

/** 未成年人授权状态（契约 Demand.consentStatus） */
export type ConsentStatus = 'GRANTED' | 'REVOKED' | 'EXPIRED' | 'NOT_REQUIRED'

/** 需求档案（契约 Demand = DemandCreate + 服务端只读字段） */
export interface Demand extends DemandCreate {
  demandNo?: string
  version?: number
  createdAt?: string
  readonly minorFlag?: boolean
  readonly consentStatus?: ConsentStatus
  readonly consentRef?: string
  readonly maskedFields?: string[]
}

/** GET /v1/demands 列表项（与 Web 端 DemandSummary 对齐，只读扩展） */
export interface DemandSummary {
  demandNo: string
  studentNo: string
  gradeBand: string
  weakSubjects: string[]
  mode: string
  version: number
  minorFlag: boolean
}

/** 匹配特征码（契约 MatchReason.featureCode，固定六项） */
export type MatchFeatureCode = 'SUBJECT' | 'TIME' | 'LOCATION' | 'STYLE' | 'SIMILAR_EFFECT' | 'CREDIT'

/** 单项匹配理由（契约 MatchReason） */
export interface MatchReason {
  featureCode: MatchFeatureCode
  featureLabel: string
  weightBps: number
  /** 对总分的贡献（0–10000 标尺） */
  contribution: number
  evidence: string
  coldStart?: boolean
}

/** 候选教师（契约 Candidate） */
export interface Candidate {
  teacherNo: string
  displayName: string
  gradeBand?: string
  styleTags?: string[]
  /** 明码单价（分/课时） */
  unitPrice: number
  availableSlots?: TimeSlot[]
  distanceMeters?: number | null
  onlineEnabled?: boolean
  creditScore?: number
  totalScore: number
  reasons: MatchReason[]
}

/** POST /v1/matches 的响应（契约 MatchResponse） */
export interface MatchResponse {
  matchNo: string
  weightVersion: string
  candidates: Candidate[]
}

/** 可放宽条件码（契约 RelaxableCondition.code） */
export type RelaxableCode = 'DISTANCE' | 'TIME' | 'STYLE' | 'BUDGET' | 'ONLINE'

/** 候选不足时的放宽建议（契约 RelaxableCondition） */
export interface RelaxableCondition {
  code: RelaxableCode
  currentValue: string
  suggestedValue: string
  /** 按建议放宽后预计可新增的候选人数 */
  estimatedNewCandidates: number
}

/**
 * 一键放宽的扩展请求参数（与 Web 端 parentApi.ts 同名字段一致）。
 * 仅作用于本次匹配检索，不改写需求档案版本。
 */
export interface RelaxOverrides {
  radiusMeters?: number
  timeSlots?: TimeSlot[]
  styleTags?: string[]
  budgetMax?: number
  onlineOnly?: boolean
}

/** POST /v1/matches 请求体（契约字段 + 可选 relaxOverrides 扩展） */
export interface MatchRequestBody {
  demandNo: string
  /** 3–5，默认 5 */
  limit?: number
  relaxOverrides?: RelaxOverrides
}

/** POST /v1/matches/{matchNo}/teachers/{teacherNo}/explain 的响应（契约 Explanation） */
export interface Explanation {
  teacherNo: string
  totalScore: number
  coldStart?: boolean
  reasons: MatchReason[]
}

/** POST /v1/trials 请求体（契约 bookTrial 内联 schema） */
export interface TrialBooking {
  demandNo: string
  teacherNo: string
  matchNo?: string
  /** ISO 8601 日期时间 */
  startAt: string
  /** ISO 8601 日期时间 */
  endAt: string
  mode: LessonMode
}

/** 试课状态（契约 Trial.status） */
export type TrialStatus =
  | 'BOOKED'
  | 'STARTED'
  | 'COMPLETED'
  | 'CANCELED'
  | 'NO_SHOW_TEACHER'
  | 'NO_SHOW_GUARDIAN'
  | 'REFUNDED'

/** 试课（契约 Trial） */
export interface Trial {
  trialNo?: string
  status?: TrialStatus
  price?: number
  startAt?: string
  endAt?: string
}

/** 四维评分（契约 FourDimensionScores，1–5 分） */
export interface FourDimensionScores {
  /** 讲得清楚 */
  clarity: number
  /** 有耐心 */
  patience: number
  /** 效果可感知 */
  effectiveness: number
  /** 守时与沟通 */
  punctuality: number
}

/** 评价角色（契约 ReviewCreate.reviewerRole） */
export type ReviewerRole = 'GUARDIAN' | 'STUDENT' | 'TEACHER'

/** POST /v1/trials/{trialNo}/reviews 请求体（契约 ReviewCreate） */
export interface ReviewCreate {
  reviewerRole: ReviewerRole
  scores: FourDimensionScores
  content?: string
  /** 学生未满 12 岁时由家长代评需置 true */
  proxyByGuardian?: boolean
}

/** 评价（契约 Review） */
export interface Review {
  reviewNo?: string
  reviewerRole?: string
  weightBps?: number
  proxyFlag?: boolean
  createdAt?: string
}

/** 订单状态（契约 Order.status） */
export type OrderStatus =
  | 'CREATED'
  | 'PAID'
  | 'IN_ESCROW'
  | 'PARTIALLY_CONSUMED'
  | 'COMPLETED'
  | 'REFUNDING'
  | 'REFUNDED'
  | 'CLOSED'

/** 订单（契约 Order） */
export interface Order {
  orderNo?: string
  status?: OrderStatus
  packageLessons?: number
  unitPrice?: number
  totalAmount?: number
  platformFeeBps?: number
  escrowTxnNo?: string | null
}

/** 课次状态（契约 Lesson.status） */
export type LessonStatus =
  | 'SCHEDULED'
  | 'STARTED'
  | 'FINISHED'
  | 'PENDING_CONFIRM'
  | 'CONFIRMED'
  | 'PENDING_ARBITRATION'
  | 'SETTLED'
  | 'CANCELED'

/** 课次（契约 Lesson） */
export interface Lesson {
  lessonNo?: string
  seqNo?: number
  status?: LessonStatus
  scheduledStart?: string
  confirmDeadline?: string
  readonly noShowParty?: 'NONE' | 'GUARDIAN' | 'TEACHER' | 'PLATFORM' | null
  readonly noShowAt?: string | null
  readonly refundRatioBps?: 0 | 5000 | 10000 | null
}

/** 订单详情（契约 OrderDetail = Order + 进度与课次列表） */
export interface OrderDetail extends Order {
  consumedLessons?: number
  remainingLessons?: number
  pendingArbitrationLessons?: number
  lessons?: Lesson[]
}

/** POST /v1/orders 请求体（契约 createOrder 内联 schema） */
export interface OrderCreate {
  demandNo: string
  teacherNo: string
  packageLessons: number
  /** 期望单价（分），用于校验明码价格未被篡改 */
  expectedUnitPrice?: number
}

/** 订单退款原因（契约 requestRefund 内联 reasonCode） */
export type OrderRefundReason = 'SWITCH_TEACHER' | 'SCHEDULE_CONFLICT' | 'EFFECT' | 'OTHER'

/** POST /v1/orders/{orderNo}/refunds 请求体（契约 requestRefund 内联 schema） */
export interface OrderRefundCreate {
  reasonCode: OrderRefundReason
  note?: string
}

/** 退款（契约 Refund） */
export interface Refund {
  refundNo?: string
  amount?: number
  status?: 'CREATED' | 'PROCESSING' | 'DONE' | 'FAILED'
  /** 承诺到账工作日数（默认 3） */
  expectedArrivalDays?: number
}

/** POST /v1/demands：为孩子创建需求档案（201 返回 Demand，含版本与授权状态） */
export function createDemand(body: DemandCreate, idemKey?: string): Promise<Demand> {
  return apiPost<Demand>('/v1/demands', body, { idempotencyKey: idemKey })
}

/** GET /v1/demands：列出当前家长名下有效需求档案 */
export function listDemands(opts?: RequestOptions): Promise<DemandSummary[]> {
  return apiGet<DemandSummary[]>('/v1/demands', opts)
}

/** PUT /v1/demands/{demandNo}：修改档案（生成新版本 version+1，旧版本保留） */
export function updateDemand(demandNo: string, body: DemandCreate, idemKey?: string): Promise<Demand> {
  return apiPut<Demand>(`/v1/demands/${encodeURIComponent(demandNo)}`, body, { idempotencyKey: idemKey })
}

/** POST /v1/matches：发起匹配；候选不足时 409，details 含 insufficientReason/relaxable */
export function createMatch(body: MatchRequestBody, idemKey?: string): Promise<MatchResponse> {
  return apiPost<MatchResponse>('/v1/matches', body, { idempotencyKey: idemKey })
}

/** POST /v1/matches/{matchNo}/teachers/{teacherNo}/explain：「为什么推荐他」追问 */
export function explainRecommendation(matchNo: string, teacherNo: string): Promise<Explanation> {
  return apiPost<Explanation>(
    `/v1/matches/${encodeURIComponent(matchNo)}/teachers/${encodeURIComponent(teacherNo)}/explain`,
    undefined,
    { omitIdempotencyKey: true }
  )
}

/** POST /v1/trials：预约低价试课（同一师生仅享一次；409 时段冲突或优惠已使用） */
export function bookTrial(body: TrialBooking, idemKey?: string): Promise<Trial> {
  return apiPost<Trial>('/v1/trials', body, { idempotencyKey: idemKey })
}

/** POST /v1/trials/{trialNo}/reviews：试课评价（同角色二次提交 409） */
export function reviewTrial(trialNo: string, body: ReviewCreate, idemKey?: string): Promise<Review> {
  return apiPost<Review>(`/v1/trials/${encodeURIComponent(trialNo)}/reviews`, body, { idempotencyKey: idemKey })
}

/** POST /v1/orders：购买课时包（资金进入第三方托管；409 价格已变化） */
export function createOrder(body: OrderCreate, idemKey?: string): Promise<Order> {
  return apiPost<Order>('/v1/orders', body, { idempotencyKey: idemKey })
}

/** GET /v1/orders/{orderNo}：订单详情（含课次进度与课次列表） */
export function getOrderDetail(orderNo: string, opts?: RequestOptions): Promise<OrderDetail> {
  return apiGet<OrderDetail>(`/v1/orders/${encodeURIComponent(orderNo)}`, opts)
}

/** POST /v1/orders/{orderNo}/lessons/{lessonNo}/confirm：确认消课（T+1 结算唯一触发来源） */
export function confirmLesson(orderNo: string, lessonNo: string, idemKey?: string): Promise<Lesson> {
  return apiPost<Lesson>(
    `/v1/orders/${encodeURIComponent(orderNo)}/lessons/${encodeURIComponent(lessonNo)}/confirm`,
    undefined,
    { idempotencyKey: idemKey }
  )
}

/** POST /v1/orders/{orderNo}/refunds：申请退费（仅未消课部分，3 个工作日内原路退回） */
export function requestOrderRefund(orderNo: string, body: OrderRefundCreate, idemKey?: string): Promise<Refund> {
  return apiPost<Refund>(`/v1/orders/${encodeURIComponent(orderNo)}/refunds`, body, { idempotencyKey: idemKey })
}

/* ------------------------------------------------------------------ */
/* 教师端业务（T047~T052：路径与字段逐字对齐真实后端实现）              */
/* 参考 backend/catalog/.../TeacherProfileController、verify/TeacherApplicationController、*/
/* credential/CredentialController、safety/web/SafetyController、                        */
/* booking/web/TeacherEarningsController；移动端不新增端点、不放宽校验。 */
/* ------------------------------------------------------------------ */

/** 教师资质核验状态（后端 TeacherProfileView.verifyStatus） */
export type TeacherVerifyStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'EXPIRED'

/** 教师账号状态（后端 TeacherProfileView.status） */
export type TeacherAccountStatus = 'ACTIVE' | 'DOWNWEIGHT' | 'FROZEN' | 'REMOVED'

/** GET /v1/teacher/profile 的响应（后端 TeacherProfileView，金额单位为分） */
export interface TeacherProfile {
  teacherNo?: string
  displayName?: string
  verifyStatus?: TeacherVerifyStatus
  /** 资质到期日（yyyy-MM-dd） */
  certExpireAt?: string
  styleTags?: string[]
  teachYears?: number
  /** 明码单价（分/课时） */
  unitPrice?: number
  onlineEnabled?: boolean
  /** 授课半径（米） */
  radiusMeters?: number | null
  creditScore?: number
  feeTier?: string
  exposureQuota?: number
  status?: TeacherAccountStatus
}

/**
 * PUT /v1/teacher/profile 请求体（后端 ProfileUpdateCommand）。
 * 注意：真实后端字段名为 `radiusM`（不是契约/Web 端的 radiusMeters），以服务端实现为准。
 */
export interface TeacherProfileUpdate {
  styleTags: string[]
  availability: TimeSlot[]
  /** 单价（分/课时），变更仅对新订单生效 */
  unitPrice: number
  onlineEnabled?: boolean
  /** 授课半径（米） */
  radiusM?: number | null
}

/** 资质材料类型（后端 CredentialService 白名单） */
export type CredentialType = 'TEACHER_QUALIFICATION' | 'PROFESSIONAL' | 'DEGREE'

/** POST /v1/teacher/credentials 的响应（后端 CredentialUpload） */
export interface CredentialUpload {
  credentialNo: string
  channel?: string
  /** null 表示尚未核验 */
  verifiedAt?: string | null
  expireAt?: string | null
  fileRef?: string
}

/** 资质材料上传入参（multipart：type/certNo/issuedAt/expireAt + file） */
export interface CredentialUploadInput {
  type: CredentialType
  certNo?: string
  /** yyyy-MM-dd */
  issuedAt?: string
  /** yyyy-MM-dd */
  expireAt?: string
  /** Taro.chooseImage / chooseMedia 取得的本地临时路径 */
  filePath: string
}

/** 入驻申请中的单条资质（后端 ApplicationSubmitCommand.certificates 项） */
export interface ApplicationCertificate {
  type: CredentialType
  certNo: string
  /** yyyy-MM-dd */
  issuedAt: string
  /** yyyy-MM-dd，可空 */
  expireAt?: string | null
}

/** POST /v1/teacher/applications 请求体（后端 ApplicationSubmitCommand） */
export interface TeacherApplicationCreate {
  /** PII 库实名引用（真实姓名不落业务库） */
  realNameRef: string
  certificates: ApplicationCertificate[]
  education: string
  teachYears: number
}

/** 入驻申请状态（后端 ApplicationView.status） */
export type TeacherApplicationStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'EXPIRED'

/** GET /v1/teacher/applications/{applicationNo} 的响应（后端 ApplicationView） */
export interface TeacherApplication {
  applicationNo?: string
  status?: TeacherApplicationStatus
  /** 驳回原因（仅 REJECTED 时非空） */
  rejectReasons?: string[]
  submittedAt?: string
  education?: string
  teachYears?: number
}

/** 教师课次（后端 TeacherLessonView；未成年人仅返回昵称） */
export interface TeacherLesson {
  lessonNo?: string
  orderNo?: string
  status?: LessonStatus | string
  scheduledStart?: string
  scheduledEnd?: string
  mode?: LessonMode
  studentNickname?: string
  readonly studentMinorFlag?: boolean
  readonly maskedFields?: string[]
  confirmDeadline?: string
  teacherCheckinAt?: string | null
  readonly noShowParty?: 'NONE' | 'GUARDIAN' | 'TEACHER' | 'PLATFORM' | null
  readonly noShowAt?: string | null
  readonly refundRatioBps?: 0 | 5000 | 10000 | null
}

/** POST /v1/teacher/lessons/{lessonNo}/checkin 的响应（后端 CheckinResult） */
export interface CheckinResult {
  checkinAt?: string
  /** 与教师授课基准点的距离（米） */
  distanceMeters?: number
  /** 是否在授课半径内（超范围时服务端直接 409，不会返回 false） */
  withinRadius?: boolean
}

/** 收入台账行（后端 EarningsPage.EarningsItem，金额单位为分，均由服务端给出） */
export interface EarningsItem {
  ledgerNo?: string
  lessonNo?: string
  /** 课时金额（分） */
  grossAmount?: number
  /** 平台服务费（分） */
  platformFee?: number
  /** 教师到手（分） */
  netAmount?: number
  settledAt?: string
}

/** GET /v1/teacher/earnings 的响应（后端 EarningsPage） */
export interface EarningsPage {
  items?: EarningsItem[]
  /** 期内到手合计（分），服务端计算 */
  periodNetTotal?: number
}

/** 日期区间查询参数（yyyy-MM-dd，后端 LocalDate） */
export interface TeacherDateRange {
  from?: string
  to?: string
}

/** GET /v1/teacher/profile：查看自己的教师档案与当前档位 */
export function getTeacherProfile(opts?: RequestOptions): Promise<TeacherProfile> {
  return apiGet<TeacherProfile>('/v1/teacher/profile', opts)
}

/** PUT /v1/teacher/profile：维护可约时段、单价、授课方式与半径（未通过审核时服务端 409） */
export function updateTeacherProfile(body: TeacherProfileUpdate, idemKey?: string): Promise<TeacherProfile> {
  return apiPut<TeacherProfile>('/v1/teacher/profile', body, { idempotencyKey: idemKey })
}

/**
 * POST /v1/teacher/applications：提交入驻申请（服务端首次提交会创建教师档案）。
 * 幂等键由服务端按「账户 + submit」固定，客户端重试复用同一个 idemKey。
 */
export function submitTeacherApplication(body: TeacherApplicationCreate, idemKey?: string): Promise<TeacherApplication> {
  return apiPost<TeacherApplication>('/v1/teacher/applications', body, { idempotencyKey: idemKey })
}

/** GET /v1/teacher/applications/{applicationNo}：查询审核进度与驳回原因 */
export function getTeacherApplication(applicationNo: string, opts?: RequestOptions): Promise<TeacherApplication> {
  return apiGet<TeacherApplication>(`/v1/teacher/applications/${encodeURIComponent(applicationNo)}`, opts)
}

/** GET /v1/teacher/lessons：教师课次列表（from/to 为 yyyy-MM-dd，可选） */
export function listTeacherLessons(range?: TeacherDateRange, opts?: RequestOptions): Promise<TeacherLesson[]> {
  return apiGet<TeacherLesson[]>('/v1/teacher/lessons', { query: { from: range?.from, to: range?.to }, ...opts })
}

/** POST /v1/teacher/lessons/{lessonNo}/finish：提交完课（202，进入家长确认流程） */
export function finishTeacherLesson(lessonNo: string, idemKey?: string): Promise<TeacherLesson> {
  return apiPost<TeacherLesson>(`/v1/teacher/lessons/${encodeURIComponent(lessonNo)}/finish`, undefined, {
    idempotencyKey: idemKey,
  })
}

/**
 * POST /v1/teacher/lessons/{lessonNo}/checkin：到课打卡。
 * 超范围/首访未共享时服务端 409，页面必须如实提示被拒原因，MUST NOT 静默通过。
 */
export function checkinLesson(
  lessonNo: string,
  body: { latitude: number; longitude: number; firstVisit?: boolean },
  idemKey?: string
): Promise<CheckinResult> {
  return apiPost<CheckinResult>(`/v1/teacher/lessons/${encodeURIComponent(lessonNo)}/checkin`, body, {
    idempotencyKey: idemKey,
  })
}

/** GET /v1/teacher/earnings：收入台账（金额与合计均以服务端为准，前端只展示不计算） */
export function getTeacherEarnings(range?: TeacherDateRange, opts?: RequestOptions): Promise<EarningsPage> {
  return apiGet<EarningsPage>('/v1/teacher/earnings', { query: { from: range?.from, to: range?.to }, ...opts })
}

/** 解析 uploadFile 返回的 ApiResult 信封（与 core/http.ts 同语义，失败抛 ApiError） */
function parseUploadEnvelope<T>(statusCode: number, raw: string): T {
  let payload: unknown = raw
  if (typeof raw === 'string' && raw) {
    try {
      payload = JSON.parse(raw)
    } catch {
      /* 保留原始字符串，交给下面按状态码兜底 */
    }
  }
  if (payload && typeof payload === 'object') {
    const body = payload as Record<string, unknown>
    if (typeof body.code === 'number') {
      if (body.code !== ErrorCode.OK) {
        throw new ApiError(body.code, typeof body.message === 'string' ? body.message : '资质材料上传失败', {
          status: statusCode,
          traceId: typeof body.traceId === 'string' ? body.traceId : undefined,
          retryable: body.code === ErrorCode.IDEM_IN_PROGRESS,
        })
      }
      return body.data as T
    }
  }
  if (statusCode >= 200 && statusCode < 300) {
    return payload as T
  }
  throw new ApiError(statusCode || 0, typeof payload === 'string' && payload ? payload : '资质材料上传失败', {
    status: statusCode,
  })
}

/**
 * POST /v1/teacher/credentials（multipart）：上传一份资质材料。
 * 微信 uploadFile 不走 core/http.ts，这里手工补 Authorization、Idempotency-Key 与信封解析。
 */
export async function uploadTeacherCredential(input: CredentialUploadInput, idemKey?: string): Promise<CredentialUpload> {
  const token = getToken()
  if (!token) {
    throw new ApiError(ErrorCode.UNAUTHORIZED, SESSION_EXPIRED_MESSAGE)
  }
  const formData: Record<string, string> = { type: input.type }
  if (input.certNo) formData.certNo = input.certNo
  if (input.issuedAt) formData.issuedAt = input.issuedAt
  if (input.expireAt) formData.expireAt = input.expireAt
  try {
    const res = await Taro.uploadFile({
      url: `${API_BASE_URL}/v1/teacher/credentials`,
      filePath: input.filePath,
      name: 'file',
      formData,
      timeout: REQUEST_TIMEOUT_MS,
      header: {
        Accept: 'application/json',
        Authorization: `Bearer ${token}`,
        'Idempotency-Key': idemKey ?? newIdempotencyKey(),
      },
    })
    return parseUploadEnvelope<CredentialUpload>(res.statusCode, res.data)
  } catch (err) {
    if (err instanceof ApiError) throw err
    const errMsg = err && typeof err === 'object' ? String((err as { errMsg?: string }).errMsg ?? '') : String(err ?? '')
    throw new ApiError(ErrorCode.NETWORK_ERROR, NETWORK_RETRYABLE_MESSAGE, { retryable: true, traceId: errMsg })
  }
}
