/**
 * 候选不足（409 INSUFFICIENT_TEACHERS）的放宽建议 → 一键放宽请求参数 的纯函数映射。
 * 契约 RelaxableCondition 仅含 code/currentValue/suggestedValue/estimatedNewCandidates，
 * relaxOverrides 为契约外扩展字段（见 parentApi.ts 注释），此处负责把建议解析回参数：
 * - DISTANCE：从建议文案解析米数（支持「10000 米内」/「10 公里内」）→ radiusMeters
 * - TIME：放宽为全周宽时段（与 mock 建议文案「每周一至周日 08:00–22:00」对应）
 * - STYLE：清空风格偏好 → styleTags: []（不限定）
 * - BUDGET：从建议文案解析预算上限（元→分，或直接分）→ budgetMax
 * - ONLINE：追加允许线上授课 → onlineOnly: true
 * 纯 TypeScript、无浏览器 API，可在 node 中运行（供冒烟脚本验证）。
 */
import type { components } from '../../../shared/api/generated/parent'
import type { RelaxOverrides } from '../../../shared/api/parentApi'

type RelaxableCondition = components['schemas']['RelaxableCondition']

export const RELAX_CODE_LABELS: Record<RelaxableCondition['code'], string> = {
  DISTANCE: '距离',
  TIME: '时段',
  STYLE: '风格',
  BUDGET: '预算',
  ONLINE: '授课模式'
}

/** 全周宽时段：任意教师可授课时段都与之有交集（mock 的 TIME 放宽建议对应此参数） */
export const ALL_WEEK_WIDE: { dayOfWeek: number; startTime: string; endTime: string }[] = [1, 2, 3, 4, 5, 6, 7].map(
  (day) => ({ dayOfWeek: day, startTime: '08:00', endTime: '22:00' })
)

/** 从建议文案解析长度（米）：「放宽至 10000 米内」→ 10000；「10 公里内」→ 10000 */
export function parseLengthMeters(text: string): number | null {
  const km = /([\d.]+)\s*(公里|km)/i.exec(text)
  if (km) {
    const value = Number.parseFloat(km[1])
    if (Number.isFinite(value) && value > 0) return Math.round(value * 1000)
  }
  const meters = /([\d.]+)\s*米/.exec(text)
  if (meters) {
    const value = Number.parseFloat(meters[1])
    if (Number.isFinite(value) && value > 0) return Math.round(value)
  }
  return null
}

/** 从建议文案解析预算上限（分）：「放宽至 320 元」→ 32000；「30000 分」→ 30000 */
export function parseBudgetFen(text: string): number | null {
  const yuan = /([\d.]+)\s*元/.exec(text)
  if (yuan) {
    const value = Number.parseFloat(yuan[1])
    if (Number.isFinite(value) && value > 0) return Math.round(value * 100)
  }
  const fen = /([\d.]+)\s*分/.exec(text)
  if (fen) {
    const value = Number.parseFloat(fen[1])
    if (Number.isFinite(value) && value > 0) return Math.round(value)
  }
  return null
}

/** 把 409 返回的 relaxable 建议合并为一组放宽参数（未识别的建议忽略，保证至少可发起重匹配） */
export function buildRelaxOverrides(relaxable: RelaxableCondition[]): RelaxOverrides {
  const overrides: RelaxOverrides = {}
  for (const item of relaxable) {
    switch (item.code) {
      case 'DISTANCE': {
        const meters = parseLengthMeters(item.suggestedValue)
        if (meters !== null) overrides.radiusMeters = meters
        break
      }
      case 'TIME': {
        overrides.timeSlots = ALL_WEEK_WIDE.map((slot) => ({ ...slot }))
        break
      }
      case 'STYLE': {
        overrides.styleTags = []
        break
      }
      case 'BUDGET': {
        const fen = parseBudgetFen(item.suggestedValue)
        if (fen !== null) overrides.budgetMax = fen
        break
      }
      case 'ONLINE': {
        overrides.onlineOnly = true
        break
      }
    }
  }
  return overrides
}
