/**
 * 教师端 API 封装：路径与 teacher-api.yaml 契约一致，类型来自生成的 teacher.ts。
 * 首次进入教师端页面时若无 token，自动调用 dev 发 token 接口换取并存储。
 */
import type { components } from './generated/teacher'
import { apiGet, apiPost, apiPut, getToken, setToken } from './http'

export type ApplicationCreate = components['schemas']['ApplicationCreate']
export type Application = components['schemas']['Application']
export type TeacherProfile = components['schemas']['TeacherProfile']
export type TeacherProfileUpdate = components['schemas']['TeacherProfileUpdate']
export type TeacherLesson = components['schemas']['TeacherLesson']
export type EarningsPage = components['schemas']['EarningsPage']
export type CreditRedemption = components['schemas']['CreditRedemption']
export type CreditRedemptionList = components['schemas']['CreditRedemptionList']
export type CreditItemType = components['schemas']['CreditRedemptionRequest']['itemType']
export type CheckinResult = components['schemas']['CheckinResult']
export type SosRecord = components['schemas']['SosRecord']

/**
 * 积分来源事件（T072 信用页「每笔积分来源可查看」）。
 * 契约 GET /v1/teacher/credit/redemptions 只返回余额/权益/兑换记录，未定义来源明细；
 * 该结构为 mock 与后续 credit_event 明细接口约定的扩展载荷。
 */
export interface CreditSourceEvent {
  eventType: string
  sourceNo: string
  delta: number
  occurredAt: string
}

export interface DevToken {
  token: string
  accountNo: string
  role: string
}

/** POST /v1/teacher/applications：提交入驻申请（Idempotency-Key 由 http 层自动携带） */
export function submitApplication(body: ApplicationCreate): Promise<Application> {
  return apiPost<Application>('/v1/teacher/applications', body)
}

/** GET /v1/teacher/applications/{applicationNo}：查询审核进度与不通过原因 */
export function getApplication(applicationNo: string): Promise<Application> {
  return apiGet<Application>(`/v1/teacher/applications/${encodeURIComponent(applicationNo)}`)
}

/** GET /v1/teacher/profile：查看自己的教师档案与当前档位 */
export function getProfile(): Promise<TeacherProfile> {
  return apiGet<TeacherProfile>('/v1/teacher/profile')
}

/** PUT /v1/teacher/profile：更新风格标签、可授课时段、授课半径与单价（非 APPROVED 返回 409/40900） */
export function updateProfile(body: TeacherProfileUpdate): Promise<TeacherProfile> {
  return apiPut<TeacherProfile>('/v1/teacher/profile', body)
}

/** GET /v1/teacher/lessons：查看课次列表（含待确认截止时间与爽约标记，未成年人信息脱敏） */
export function listTeacherLessons(): Promise<TeacherLesson[]> {
  return apiGet<TeacherLesson[]>('/v1/teacher/lessons')
}

/** GET /v1/teacher/earnings：收入明细（按课次结算台账，gross / platformFee / net 三项分列） */
export function listEarnings(): Promise<EarningsPage> {
  return apiGet<EarningsPage>('/v1/teacher/earnings')
}

/** GET /v1/teacher/credit/redemptions：可兑换权益与兑换记录（含当前可用积分） */
export function listCreditRedemptions(): Promise<CreditRedemptionList> {
  return apiGet<CreditRedemptionList>('/v1/teacher/credit/redemptions')
}

/** POST /v1/teacher/credit/redemptions：兑换权益（仅曝光配额/派单优先级/费率档位） */
export function redeemCredit(itemType: CreditItemType): Promise<CreditRedemption> {
  return apiPost<CreditRedemption>('/v1/teacher/credit/redemptions', { itemType })
}

/** GET /v1/teacher/credit/sources：积分来源明细（T072 扩展；mock 提供，真实后端后续接 credit_event） */
export function listCreditSources(): Promise<CreditSourceEvent[]> {
  return apiGet<CreditSourceEvent[]>('/v1/teacher/credit/sources')
}

/** POST /v1/teacher/lessons/{lessonNo}/checkin：到课打卡（首访必须已开启行程共享） */
export function checkinLesson(
  lessonNo: string,
  body: { latitude: number; longitude: number; firstVisit?: boolean }
): Promise<CheckinResult> {
  return apiPost<CheckinResult>(`/v1/teacher/lessons/${encodeURIComponent(lessonNo)}/checkin`, body)
}

/** POST /v1/teacher/safety/sos：一键求助（同步家长与平台运营） */
export function triggerSos(body: {
  lessonNo: string
  latitude: number
  longitude: number
}): Promise<SosRecord> {
  return apiPost<SosRecord>('/v1/teacher/safety/sos', body)
}

/**
 * POST /v1/teacher/safety/trip-share：开启/关闭行程共享（T083 扩展；契约未定义，
 * mock 与后续后端按此约定实现）。
 */
export function setTripShare(lessonNo: string, enabled: boolean): Promise<{
  lessonNo: string
  tripShared: boolean
  etaMinutes: number | null
}> {
  return apiPost('/v1/teacher/safety/trip-share', { lessonNo, enabled })
}

/** POST /v1/auth/token：开发联调用 token 发放，成功后写入 localStorage */
export async function issueDevToken(username: string): Promise<DevToken> {
  const data = await apiPost<DevToken>('/v1/auth/token', { username, role: 'TEACHER' })
  if (data?.token) {
    setToken(data.token)
  }
  return data
}

/** 页面进入时调用：localStorage 无 token 则自动换取并存储 */
export async function ensureTeacherToken(username = 'teacher-dev'): Promise<DevToken | null> {
  if (getToken()) {
    return null
  }
  return issueDevToken(username)
}
