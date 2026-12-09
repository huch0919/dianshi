/**
 * 页面通用小工具（家长/教师分包共用）：读取路由参数、登录守卫、页面跳转与回退。
 * 目的只有一个——保证每个页面都有明确的下一步出口，MUST NOT 出现无出口死胡同（SC-107）。
 */
import Taro from '@tarojs/taro'
import { LOGIN_PAGE, PARENT_HOME, TEACHER_HOME, restoreSession } from './auth'

/** 当前页面路径与查询串（用于登录后深链回跳） */
export function currentPageUrl(): string {
  const router = Taro.getCurrentInstance().router
  const path = router?.path ?? ''
  const params = router?.params ?? {}
  const query = Object.keys(params)
    .filter((key) => typeof params[key] === 'string' && params[key] !== '')
    .map((key) => `${encodeURIComponent(key)}=${encodeURIComponent(String(params[key]))}`)
    .join('&')
  return query ? `/${path}?${query}` : `/${path}`
}

/** 读取当前页查询参数（统一成字符串，缺失返回空对象） */
export function readPageParams(): Record<string, string> {
  const params = Taro.getCurrentInstance().router?.params ?? {}
  const out: Record<string, string> = {}
  for (const key of Object.keys(params)) {
    const value = params[key]
    if (typeof value === 'string' && value !== '') {
      out[key] = value
    }
  }
  return out
}

/** 拼接带查询串的页面地址（值统一编码，避免中文/逗号破坏参数） */
export function buildPageUrl(path: string, params: Record<string, string | number | undefined | null>): string {
  const parts: string[] = []
  for (const key of Object.keys(params)) {
    const value = params[key]
    if (value === undefined || value === null || value === '') continue
    parts.push(`${encodeURIComponent(key)}=${encodeURIComponent(String(value))}`)
  }
  return parts.length > 0 ? `${path}?${parts.join('&')}` : path
}

/**
 * 分包页登录守卫：无本地会话时跳登录页并带上回跳地址，返回 false。
 * 有会话但 token 已过期的情况由 core/http.ts 的 401 静默重登兜住。
 */
export function requireSession(): boolean {
  if (restoreSession()) return true
  const url = buildPageUrl(LOGIN_PAGE, { redirect: currentPageUrl() })
  Taro.redirectTo({ url }).catch(() => {
    Taro.reLaunch({ url }).catch(() => undefined)
  })
  return false
}

/** 打开页面；navigateTo 失败（页面栈满等）时降级 reLaunch，保证仍有去向 */
export function openPage(url: string): void {
  Taro.navigateTo({ url }).catch(() => {
    Taro.reLaunch({ url }).catch(() => undefined)
  })
}

/** 回到当前角色的首页；没有会话时回登录页 */
export function backHome(): void {
  const role = restoreSession()
  Taro.reLaunch({ url: role ? (role === 'TEACHER' ? TEACHER_HOME : PARENT_HOME) : LOGIN_PAGE }).catch(() => undefined)
}
