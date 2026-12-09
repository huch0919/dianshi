/**
 * 科目入口可见性（T074，R2 兜底开关的客户端读取）。
 *
 * 与 Web 端共用同一端点：运营在运营端按「科目 × 学段 × 地区」隐藏入口后，
 * 小程序刷新页面即生效，无需发版。读取失败 MUST NOT 影响建档——保持全量科目。
 */
import { apiGet } from '../core/http'

export interface SubjectVisibilityView {
  hiddenSubjects?: string[]
}

/** GET /v1/parent/subject-visibility：取当前应隐藏的科目码 */
export function getSubjectVisibility(params?: { gradeBand?: string }): Promise<SubjectVisibilityView> {
  const query = params?.gradeBand ? `?gradeBand=${encodeURIComponent(params.gradeBand)}` : ''
  return apiGet<SubjectVisibilityView>(`/v1/parent/subject-visibility${query}`, { silent: true })
}
