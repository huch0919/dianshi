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
