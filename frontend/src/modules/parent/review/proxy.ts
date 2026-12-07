/**
 * 家长与学生双评（T072，FR-025）。
 * 学生 <12 岁由家长代评：学生评价卡片出现「家长代评」开关，置 true 时评价记 proxyFlag。
 */

/** 代评年龄阈值：未满 12 岁由家长代评。 */
export const PROXY_AGE_THRESHOLD = 12

/** 学生 <12 岁才显示「家长代评」开关；年龄缺失或非法时不显示。 */
export function shouldShowProxySwitch(studentAge?: number | null): boolean {
  return typeof studentAge === 'number' && Number.isFinite(studentAge) && studentAge < PROXY_AGE_THRESHOLD
}
