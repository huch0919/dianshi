/**
 * 微信身份认证与会话（tasks.md T017 / spec FR-101、FR-102、FR-103、FR-121）。
 *
 * 链路：`wx.login()` 取 code → `POST /v1/auth/wechat/login`
 *   - bound=true  → 存 JWT + 角色 + 账号，按角色进对应首页（服务端复用 JwtTokenService，
 *     因此 AuthInterceptor 与全部 `/v1/**` 角色前缀校验零改动）；
 *   - bound=false → 返回「需绑定手机号」态，由登录页（T024）走 getPhoneNumber 授权后 `bind`。
 *
 * 冷启动：`restoreSession()` 只看本地存储（不依赖内存态），无 token 返回 null，
 * 由 app.ts 留在登录引导页，MUST NOT 白屏（FR-103、SC-107）。
 *
 * 安全：AppSecret 只在服务端使用，本文件 MUST NOT 出现任何密钥；订阅模板 ID 亦不在前端。
 */
import Taro from '@tarojs/taro'
import { ApiError, setSilentReauthHandler } from './http'
import { wechatBind, wechatLogin, type AccountRole, type BindConflictReason, type WechatLoginResult } from '../api/client'
import { clearSession, getRole, getToken, setAccountId, setAccountNo, setRole, setToken } from './storage'
import { clearCache } from './cache'

/** 家长首页（分包 parent） */
export const PARENT_HOME = '/pages/parent/home'
/** 教师首页（分包 teacher） */
export const TEACHER_HOME = '/pages/teacher/home'
/** 角色分流页（主包 common，T025） */
export const ROLE_ENTRY_PAGE = '/pages/common/role-entry'
/** 登录页（主包 common，T024） */
export const LOGIN_PAGE = '/pages/common/login'
/** 教师入驻引导页（分包 teacher，T048） */
export const TEACHER_ONBOARDING = '/pages/teacher/onboarding'

/** 按角色给出对应首页路径 */
export function homePageOf(role: AccountRole | null | undefined): string {
  return role === 'TEACHER' ? TEACHER_HOME : PARENT_HOME
}

/** wx.login() 的临时凭证；失败返回 null（调用方给出「可重试」反馈，不抛错） */
async function fetchWxCode(): Promise<string | null> {
  try {
    const res = await Taro.login()
    return res && res.code ? res.code : null
  } catch {
    return null
  }
}

/** 把登录成功结果写入本地会话；缺 token 视为服务端异常，不落半个会话 */
function persistSession(result: WechatLoginResult): boolean {
  if (!result.token) return false
  setToken(result.token)
  if (result.role) setRole(result.role)
  if (result.accountNo) setAccountNo(result.accountNo)
  if (typeof result.accountId === 'number') setAccountId(String(result.accountId))
  return true
}

/** 需要绑定手机号的中间态（bound=false） */
export interface NeedBindState {
  /** 本次 wx.login() 的 code，供 bindPhone 复用（服务端也可接受重新获取的 code） */
  code: string
  bound: false
}

/** login 的结果：已登录（角色）/ 需绑定 / 失败 */
export type LoginOutcome =
  | { kind: 'authorized'; role: AccountRole; result: WechatLoginResult }
  | { kind: 'need-bind'; state: NeedBindState }
  | { kind: 'failed'; message: string }

/**
 * 微信登录：`Taro.login()` → `POST /v1/auth/wechat/login`。
 * 该端点契约未要求 Idempotency-Key（见 api/client.ts 的 wechatLogin）。
 */
export async function login(): Promise<LoginOutcome> {
  const code = await fetchWxCode()
  if (!code) {
    return { kind: 'failed', message: '微信登录未就绪，可重试，不会重复提交' }
  }
  try {
    const result = await wechatLogin(code)
    if (result.bound && result.token) {
      if (!persistSession(result)) {
        return { kind: 'failed', message: '登录响应缺少登录态，请稍后重试' }
      }
      return { kind: 'authorized', role: result.role ?? 'GUARDIAN', result }
    }
    // 未绑定：不落 token，交由页面引导手机号授权（T024）
    return { kind: 'need-bind', state: { code, bound: false } }
  } catch (err) {
    return { kind: 'failed', message: describeError(err, '登录失败，请重试') }
  }
}

/**
 * 绑定冲突的三种文案（契约 BindConflict.reason）。
 * 原则：任何失败态都要给出下一步出口，MUST NOT 出现无出口死胡同（SC-107）。
 */
export function describeBindConflict(reason: BindConflictReason | undefined): string {
  switch (reason) {
    case 'OPENID_ALREADY_BOUND':
      return '该微信已绑定其它账号，请先在「我的-账号」解绑后重试'
    case 'PHONE_IS_TEACHER':
      return '该手机号已是教师账号，请前往教师端完成入驻后登录'
    case 'PHONE_SECONDARY_ISSUE':
      return '该手机号可能已换主，需人工核验后才能绑定，请联系客服'
    default:
      return '绑定未完成，可重试或联系客服'
  }
}

/** 绑定结果：成功（角色）/ 冲突（含建议动作）/ 失败 */
export type BindOutcome =
  | { kind: 'bound'; role: AccountRole; newAccount?: boolean }
  /** PHONE_IS_TEACHER 专用：需要跳教师入驻引导（T048） */
  | { kind: 'conflict-teacher'; message: string }
  | { kind: 'conflict'; reason?: BindConflictReason; message: string }
  | { kind: 'failed'; message: string }

/**
 * 手机号授权后绑定：`POST /v1/auth/wechat/bind`（契约要求 Idempotency-Key，由 http 自动注入；
 * 页面重试请传入同一个 idemKey，保证 FR-121 不重复开通账号）。
 */
export async function bindPhone(code: string, phoneCode: string, idemKey?: string): Promise<BindOutcome> {
  try {
    const result = await wechatBind(code, phoneCode, idemKey)
    if (result.bound && result.token) {
      if (!persistSession(result)) {
        return { kind: 'failed', message: '绑定成功但登录态异常，请重新登录' }
      }
      const role = result.role ?? 'GUARDIAN'
      return { kind: 'bound', role, newAccount: result.newAccount === true }
    }
    return { kind: 'failed', message: '绑定未完成，可重试，不会重复提交' }
  } catch (err) {
    if (err instanceof ApiError && err.status === 409) {
      const reason = readBindReason(err)
      const message = reason ? describeBindConflict(reason) : err.message || describeBindConflict(undefined)
      return reason === 'PHONE_IS_TEACHER' ? { kind: 'conflict-teacher', message } : { kind: 'conflict', reason, message }
    }
    return { kind: 'failed', message: describeError(err, '绑定失败，可重试，不会重复提交') }
  }
}

/** 从 409 错误里取绑定冲突原因：服务端可能平铺 `reason`，也可能只在 message 前缀给出错误名 */
function readBindReason(err: ApiError): BindConflictReason | undefined {
  const raw = err.details?.reason
  if (typeof raw === 'string') {
    if (raw === 'OPENID_ALREADY_BOUND' || raw === 'PHONE_IS_TEACHER' || raw === 'PHONE_SECONDARY_ISSUE') {
      return raw
    }
  }
  const text = `${err.message ?? ''}`
  if (text.includes('PHONE_IS_TEACHER')) return 'PHONE_IS_TEACHER'
  if (text.includes('OPENID_ALREADY_BOUND')) return 'OPENID_ALREADY_BOUND'
  if (text.includes('PHONE_SECONDARY_ISSUE')) return 'PHONE_SECONDARY_ISSUE'
  return undefined
}

/** 把任意异常转成给用户看的中文短句 */
function describeError(err: unknown, fallback: string): string {
  if (err instanceof ApiError) return err.message || fallback
  return fallback
}

/**
 * 静默重登：清掉失效 token 后重新走一次微信登录。
 * 成功（拿到新 token）返回 true；未绑定或失败返回 false，由 http 侧清会话跳登录页。
 * 说明：本函数在 core/http.ts 模块加载时注册，避免 http ↔ auth 的循环依赖。
 */
export async function trySilentReauth(): Promise<boolean> {
  clearSession()
  const outcome = await login()
  return outcome.kind === 'authorized'
}

setSilentReauthHandler(trySilentReauth)

/**
 * 冷启动恢复会话：有 token（且本地存有角色）即视为已登录。
 * 这里「按存在判断」而不是解析 JWT 过期时间——JWT 校验权在服务端，
 * 真正过期会由 http 层的 401 静默重登链路兜住（避免前端自造过期语义）。
 */
export function restoreSession(): AccountRole | null {
  if (!getToken()) return null
  const role = getRole()
  if (role === 'TEACHER') return 'TEACHER'
  if (role === 'GUARDIAN') return 'GUARDIAN'
  // token 在但角色缺失（极少数：老版本存储被清理），按未登录处理，让用户重新走一次登录
  clearSession()
  return null
}

/** 退出登录：清本地会话与首屏缓存（服务端 JWT 自然过期，无状态端点） */
export function signOut(): void {
  clearSession()
  clearCache()
}

/**
 * 按角色跳到对应首页（冷启动与登录成功后统一入口）。
 * 用 reLaunch 关闭全部页面栈，避免用户在分流页/登录页留下回不去的死页。
 */
export function gotoRoleHome(role: AccountRole | null | undefined): Promise<void> {
  return Taro.reLaunch({ url: homePageOf(role) }).then(() => undefined)
}
