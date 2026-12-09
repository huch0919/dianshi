/**
 * 家长端 API 封装：路径与 parent-api.yaml 契约一致，类型来自生成的 parent.ts。
 * /v1/demands、/v1/matches 需 GUARDIAN token：进入家长端页面时若无 token，
 * 自动调用 dev 发 token 接口换取并存储。
 */
import type { components, operations } from './generated/parent'
import { apiGet, apiPost, apiPut, getToken, setToken } from './http'

export type DemandCreate = components['schemas']['DemandCreate']
export type Demand = components['schemas']['Demand']
export type MatchResponse = components['schemas']['MatchResponse']
export type Candidate = components['schemas']['Candidate']
export type MatchReason = components['schemas']['MatchReason']
export type Explanation = components['schemas']['Explanation']
export type RelaxableCondition = components['schemas']['RelaxableCondition']
export type Trial = components['schemas']['Trial']
export type ReviewCreate = components['schemas']['ReviewCreate']
export type Review = components['schemas']['Review']
export type Refund = components['schemas']['Refund']
export type Order = components['schemas']['Order']
export type OrderDetail = components['schemas']['OrderDetail']
export type Lesson = components['schemas']['Lesson']
export type LessonMode = components['schemas']['LessonMode']

/** bookTrial 请求体：契约 POST /v1/trials 内联 schema */
export type TrialBooking = operations['bookTrial']['requestBody']['content']['application/json']
/** createOrder 请求体：契约 POST /v1/orders 内联 schema */
export type OrderCreate = operations['createOrder']['requestBody']['content']['application/json']
/** requestOrderRefund 请求体：契约 POST /v1/orders/{orderNo}/refunds 内联 schema */
export type OrderRefundCreate =
  operations['requestRefund']['requestBody']['content']['application/json']

/**
 * relaxOverrides：契约未定义的「一键放宽」扩展请求参数（T110/T039，真实后端与 mock 按约定支持）。
 * 放宽仅作用于本次匹配检索条件，不改写需求档案版本：
 * - radiusMeters：放宽线下检索半径（米）
 * - timeSlots：替换需求的可上课时段（如放宽为全周宽时段）
 * - styleTags：替换/清空风格偏好（空数组表示不限定）
 * - budgetMax：放宽单课时预算上限（分）
 * - onlineOnly：在原模式基础上追加允许线上授课（如 OFFLINE 因距离不足 3 位时放开线上）
 */
export interface RelaxOverrides {
  radiusMeters?: number
  timeSlots?: { dayOfWeek?: number; startTime?: string; endTime?: string }[]
  styleTags?: string[]
  budgetMax?: number
  onlineOnly?: boolean
}

/** createMatch 请求体：契约字段 + 可选 relaxOverrides 扩展 */
export interface MatchRequestBody {
  demandNo: string
  /** 3–5，默认 5 */
  limit?: number
  relaxOverrides?: RelaxOverrides
}

/** 科目入口可见性（T074）：运营开关实时生效，前端仅按返回码不渲染对应科目 */
export interface SubjectVisibilityView {
  hiddenSubjects: string[]
}

/**
 * GET /v1/parent/subject-visibility：按学段/地区取应隐藏的科目码。
 * 读取失败时调用方应保持全量科目（兜底开关不可用不得影响建档）。
 */
export function getSubjectVisibility(params?: {
  gradeBand?: string
  region?: string
}): Promise<SubjectVisibilityView> {
  const query = new URLSearchParams()
  if (params?.gradeBand) query.set('gradeBand', params.gradeBand)
  if (params?.region) query.set('region', params.region)
  const suffix = query.toString()
  return apiGet<SubjectVisibilityView>(`/v1/parent/subject-visibility${suffix ? `?${suffix}` : ''}`)
}

/** POST /v1/demands：为孩子创建需求档案（201 返回 Demand，含版本与授权状态） */
export function createDemand(body: DemandCreate): Promise<Demand> {
  return apiPost<Demand>('/v1/demands', body)
}

/** 需求档案摘要（GET /v1/demands 列表项，契约外只读扩展，供匹配页选择发起） */
export interface DemandSummary {
  demandNo: string
  studentNo: string
  gradeBand: string
  weakSubjects: string[]
  mode: string
  version: number
  minorFlag: boolean
}

/** GET /v1/demands：列出当前家长名下有效需求档案（匹配页无 demandNo 时选择发起） */
export function listDemands(): Promise<DemandSummary[]> {
  return apiGet<DemandSummary[]>('/v1/demands')
}

/** PUT /v1/demands/{demandNo}：修改档案（生成新版本 version+1，旧版本保留） */
export function updateDemand(demandNo: string, body: DemandCreate): Promise<Demand> {
  return apiPut<Demand>(`/v1/demands/${encodeURIComponent(demandNo)}`, body)
}

/** POST /v1/matches：发起匹配；候选不足 3 位时抛 ApiError（status=409，details 含 insufficientReason/relaxable） */
export function createMatch(body: MatchRequestBody): Promise<MatchResponse> {
  return apiPost<MatchResponse>('/v1/matches', body)
}

/** POST /v1/matches/{matchNo}/teachers/{teacherNo}/explain：追问「为什么推荐他」，与首次展示一致 */
export function explainRecommendation(matchNo: string, teacherNo: string): Promise<Explanation> {
  return apiPost<Explanation>(
    `/v1/matches/${encodeURIComponent(matchNo)}/teachers/${encodeURIComponent(teacherNo)}/explain`
  )
}

/** POST /v1/trials：预约低价试课（同一师生仅享一次）；409 时段冲突或试课优惠已使用 */
export function bookTrial(body: TrialBooking): Promise<Trial> {
  return apiPost<Trial>('/v1/trials', body)
}

/** POST /v1/trials/{trialNo}/reviews：试课三方评价（家长/学生/教师各一条）；同角色二次 409 */
export function reviewTrial(trialNo: string, body: ReviewCreate): Promise<Review> {
  return apiPost<Review>(`/v1/trials/${encodeURIComponent(trialNo)}/reviews`, body)
}

/** POST /v1/trials/{trialNo}/refund：首课不满意全额退款；202 受理，3 个工作日内原路退回 */
export function refundTrial(trialNo: string): Promise<Refund> {
  return apiPost<Refund>(`/v1/trials/${encodeURIComponent(trialNo)}/refund`)
}

/** POST /v1/orders：购买课时包（资金进入第三方托管）；409 价格已变化 */
export function createOrder(body: OrderCreate): Promise<Order> {
  return apiPost<Order>('/v1/orders', body)
}

/** GET /v1/orders/{orderNo}：查看订单、课次与托管余额 */
export function getOrder(orderNo: string): Promise<OrderDetail> {
  return apiGet<OrderDetail>(`/v1/orders/${encodeURIComponent(orderNo)}`)
}

/** GET /v1/orders/{orderNo}：订单详情页数据源（消课进度 + 课次列表），与 getOrder 同路径 */
export function getOrderDetail(orderNo: string): Promise<OrderDetail> {
  return apiGet<OrderDetail>(`/v1/orders/${encodeURIComponent(orderNo)}`)
}

/**
 * POST /v1/orders/{orderNo}/lessons/{lessonNo}/confirm：确认消课（结算唯一触发来源）。
 * 202 受理并按 confirmed 结果 T+1 异步结算；409 课次状态不允许确认（如未完课 / 已进入待仲裁）；
 * 重复确认幂等：mock 返回首次确认结果，状态不再变化。
 */
export function confirmLesson(orderNo: string, lessonNo: string): Promise<Lesson> {
  return apiPost<Lesson>(
    `/v1/orders/${encodeURIComponent(orderNo)}/lessons/${encodeURIComponent(lessonNo)}/confirm`
  )
}

/**
 * POST /v1/orders/{orderNo}/refunds：申请退费（仅未消课部分，consumed 部分不退）。
 * 202 受理返回 Refund{refundNo, amount, expectedArrivalDays}，3 个工作日内原路退回。
 */
export function requestOrderRefund(orderNo: string, body: OrderRefundCreate): Promise<Refund> {
  return apiPost<Refund>(`/v1/orders/${encodeURIComponent(orderNo)}/refunds`, body)
}

/** 家长端行程共享状态（T083 扩展；契约未定义，mock 与后续后端按此约定实现） */
export interface TripStatus {
  lessonNo: string
  tripShared: boolean
  etaMinutes: number | null
  updatedAt: string | null
}

/** GET /v1/parent/lessons/{lessonNo}/trip：查看教师行程共享与预计到达时间 */
export function getTripStatus(lessonNo: string): Promise<TripStatus> {
  return apiGet<TripStatus>(`/v1/parent/lessons/${encodeURIComponent(lessonNo)}/trip`)
}

export interface DevToken {
  token: string
  accountNo: string
  role: string
}

/** POST /v1/auth/token：开发联调用 token 发放（GUARDIAN 角色），成功后写入 localStorage */
export async function issueDevToken(username: string): Promise<DevToken> {
  const data = await apiPost<DevToken>('/v1/auth/token', { username, role: 'GUARDIAN' })
  if (data?.token) {
    setToken(data.token)
  }
  return data
}

/**
 * 页面进入时调用：localStorage 无 token 则自动换取并存储。
 * 注意：token 存储键 dianshi.token 由家长端与教师端共用，同一浏览器先后演示双角色时
 * 以最后登录角色为准（后登录会覆盖先登录的 token）。
 */
export async function ensureGuardianToken(username = 'guardian-dev'): Promise<DevToken | null> {
  if (getToken()) {
    return null
  }
  return issueDevToken(username)
}
