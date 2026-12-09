/**
 * 统一请求封装（对齐契约 specs/002-mobile-app-spec/contracts/mobile-api.yaml
 * 与 backend/platform-common 的 ApiResult 语义、frontend/src/shared/api/http.ts 的行为）：
 *
 * 1) 响应信封 `{code:number, message:string, traceId?:string, data:T}`；`code !== 0` 抛 `ApiError`；
 * 2) 错误体若为契约 Error 结构（code 为字符串，如绑定冲突 `BIND_CONFLICT`），
 *    把剩余字段（reason/relaxable 等）解析到 `ApiError.details`，供页面按语义分流；
 * 3) POST/PUT/DELETE 自动注入 `Idempotency-Key`（契约 required，maxLength 96）；
 *    登录端点 `POST /v1/auth/wechat/login` 契约未声明该头，用 `omitIdempotencyKey` 关闭；
 * 4) `Authorization: Bearer <token>` 取自本地存储；
 * 5) 401 / 40100 触发一次静默重登（core/auth.ts 注册的处理函数）后重放请求，
 *    仍失败则清会话并跳登录页（FR-103：不白屏、有出口）；
 * 6) 网络失败/超时（15s）返回 `retryable=true` 的可重试错误，文案明确「可重试，不会重复提交」
 *    ——因为幂等键已由调用方持有，重试不会重复提交（spec Edge Cases）。
 */
import Taro from '@tarojs/taro'
import { API_BASE_URL, REQUEST_TIMEOUT_MS } from './config'
import { getToken, clearSession } from './storage'
import { newIdempotencyKey } from './uuid'

/** 统一响应信封（backend/platform-common/.../ApiResult.java） */
export interface ApiResult<T> {
  code: number
  message: string
  traceId?: string
  data: T
}

/**
 * 业务错误码常量，逐项对齐 backend/platform-common/src/main/java/com/dianshi/common/error/ErrorCode.java。
 * 注意：42202 号段已在服务端永久保留（学科拦截废弃），前端不再使用。
 */
export const ErrorCode = {
  /** 成功 */
  OK: 0,
  /** 请求参数不合法（HTTP 400） */
  BAD_REQUEST: 40000,
  /** 未认证或登录已过期（HTTP 401） */
  UNAUTHORIZED: 40100,
  /** 无权访问该资源（HTTP 403） */
  FORBIDDEN: 40300,
  /** 资源不存在（HTTP 404） */
  NOT_FOUND: 40400,
  /** 资源状态冲突（HTTP 409） */
  CONFLICT: 40900,
  /** 幂等键与首次请求参数不一致（HTTP 409） */
  IDEM_CONFLICT: 40901,
  /** 相同幂等键的请求正在处理中（HTTP 409） */
  IDEM_IN_PROGRESS: 40902,
  /** 首次结果已过期，无法重放（HTTP 409） */
  IDEM_RESULT_UNAVAILABLE: 40903,
  /** 缺少监护人同意（HTTP 422） */
  MINOR_CONSENT_REQUIRED: 42200,
  /** 可用教师不足（HTTP 409） */
  INSUFFICIENT_TEACHERS: 42201,
  /** 网络层失败（非服务端业务码，客户端自定义，便于页面判定「可重试」） */
  NETWORK_ERROR: -1,
} as const

/** 网络层失败（超时/断网）使用的提示文案：含「可重试，不会重复提交」 */
export const NETWORK_RETRYABLE_MESSAGE = '网络不稳定，请求未完成；可重试，不会重复提交'

/** 登录失效统一提示 */
export const SESSION_EXPIRED_MESSAGE = '登录已过期，请重新登录'

/** 业务异常：由 code !== 0 或 HTTP 非 2xx 抛出 */
export class ApiError extends Error {
  /** 业务错误码（ErrorCode）；网络层失败为 ErrorCode.NETWORK_ERROR */
  readonly code: number
  /** HTTP 状态码；网络层失败为 undefined */
  readonly status?: number
  /** 服务端链路追踪号，反馈问题时带上便于定位 */
  readonly traceId?: string
  /**
   * 错误体中除 code/message/traceId/data 外的剩余字段平铺，
   * 例如绑定冲突的 `reason`、候选不足的 `relaxable`。
   */
  readonly details?: Record<string, unknown>
  /** 是否可安全重试（网络失败/超时、IDEM_IN_PROGRESS 为 true） */
  readonly retryable: boolean

  constructor(
    code: number,
    message: string,
    options?: { status?: number; traceId?: string; details?: Record<string, unknown>; retryable?: boolean }
  ) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.status = options?.status
    this.traceId = options?.traceId
    this.details = options?.details
    this.retryable = options?.retryable === true
  }

  /** 错误体扩展字段上的字符串快捷读取（如 `err.detail('reason')`） */
  detail(key: string): unknown {
    return this.details?.[key]
  }
}

export interface RequestOptions {
  /** 显式指定幂等键（POST/PUT/DELETE 生效）；同一动作重试请复用同一个值 */
  idempotencyKey?: string
  /** 关闭自动注入幂等键（仅用于契约未声明该头的端点，如微信登录） */
  omitIdempotencyKey?: boolean
  /** 额外请求头 */
  headers?: Record<string, string>
  /** 查询参数，拼在 URL 后（GET 常用，如 eventType 过滤） */
  query?: Record<string, string | number | boolean | undefined | null>
  /** true 时不自动弹 Toast，由页面自行呈现错误 */
  silent?: boolean
}

type HttpMethod = 'GET' | 'POST' | 'PUT' | 'DELETE'

/** 静默重登处理函数：由 core/auth.ts 在模块加载时注册（避免 http ↔ auth 循环依赖） */
type SilentReauthHandler = () => Promise<boolean>
let silentReauthHandler: SilentReauthHandler | null = null

/** 注册静默重登实现；`core/auth.ts` 在导入时调用，app 入口必然加载 */
export function setSilentReauthHandler(handler: SilentReauthHandler): void {
  silentReauthHandler = handler
}

/** 登录页路径：会话失效统一落到这里，深链回跳由 login 页自行处理 */
const LOGIN_PAGE = '/pages/common/login'

/**
 * 匿名认证端点前缀（`/v1/auth/wechat/login`、`/v1/auth/wechat/bind`）。
 * 这类请求本身就在建立登录态，401 MUST NOT 再触发静默重登——否则会形成
 * 「重登 → 又 401 → 又重登」的无限递归。
 */
const ANONYMOUS_AUTH_PREFIX = '/v1/auth/'

/** 正在进行中的静默重登（并发请求共享同一次重登，避免风暴） */
let reauthPromise: Promise<boolean> | null = null

/** 触发一次静默重登；同一时刻只允许一次在途 */
async function runSilentReauth(): Promise<boolean> {
  if (!silentReauthHandler) return false
  if (!reauthPromise) {
    reauthPromise = silentReauthHandler()
      .catch(() => false)
      .then((ok) => {
        reauthPromise = null
        return ok
      })
  }
  return reauthPromise
}

/** 会话彻底失效：清本地会话 + 跳登录页（保证有出口，不出现死胡同，SC-107） */
function redirectToLogin(): void {
  clearSession()
  Taro.reLaunch({ url: LOGIN_PAGE }).catch(() => {
    // reLaunch 失败（极少数基础库异常）时降级为 navigateTo，仍给用户一条出路
    Taro.navigateTo({ url: LOGIN_PAGE }).catch(() => undefined)
  })
}

/** 提取错误体中除 code/message/traceId/data 外的剩余字段 */
function extractErrorDetails(body: Record<string, unknown>): Record<string, unknown> | undefined {
  const details: Record<string, unknown> = {}
  for (const key of Object.keys(body)) {
    if (key === 'code' || key === 'message' || key === 'traceId' || key === 'data') continue
    details[key] = body[key]
  }
  return Object.keys(details).length > 0 ? details : undefined
}

/** 是否为「未认证」：HTTP 401 或业务码 40100 */
function isUnauthorized(status: number | undefined, code: number | undefined): boolean {
  return status === 401 || code === ErrorCode.UNAUTHORIZED
}

/** 解析响应：成功返回 data，失败抛 ApiError（返回 false 表示需要静默重登后重放） */
function parseEnvelope<T>(
  status: number | undefined,
  payload: unknown,
  fallbackMessage = '请求失败'
): { ok: true; data: T } | { ok: false; unauthorized: boolean; error: ApiError } {
  if (payload && typeof payload === 'object') {
    const body = payload as Record<string, unknown>
    // 情形一：标准 ApiResult 信封（服务端 GlobalExceptionHandler 统一产出）
    if (typeof body.code === 'number') {
      const envelope = payload as ApiResult<T>
      if (envelope.code !== ErrorCode.OK) {
        const unauthorized = isUnauthorized(status, envelope.code)
        return {
          ok: false,
          unauthorized,
          error: new ApiError(envelope.code, envelope.message || fallbackMessage, {
            status,
            traceId: envelope.traceId,
            details: extractErrorDetails(body),
            retryable: envelope.code === ErrorCode.IDEM_IN_PROGRESS,
          }),
        }
      }
      return { ok: true, data: envelope.data }
    }
    // 情形二：契约 Error 结构（code 为字符串错误码，如 BIND_CONFLICT）
    if (typeof body.code === 'string') {
      const details = extractErrorDetails(body) ?? {}
      details.contractCode = body.code
      const message = typeof body.message === 'string' && body.message ? body.message : fallbackMessage
      return {
        ok: false,
        unauthorized: isUnauthorized(status, undefined),
        error: new ApiError(status ?? 0, message, {
          status,
          traceId: typeof body.traceId === 'string' ? body.traceId : undefined,
          details,
        }),
      }
    }
    // 2xx 且非信封：视为裸响应体（少数端点直接返回对象）
    if ((status ?? 200) >= 200 && (status ?? 200) < 300) {
      return { ok: true, data: payload as T }
    }
  }
  const message = typeof payload === 'string' && payload ? payload : fallbackMessage
  return {
    ok: false,
    unauthorized: isUnauthorized(status, undefined),
    error: new ApiError(status ?? 0, message, { status }),
  }
}

/** 拼接完整 URL 与查询串 */
function buildUrl(path: string, query?: RequestOptions['query']): string {
  const url = /^https?:\/\//i.test(path) ? path : `${API_BASE_URL}${path.startsWith('/') ? path : `/${path}`}`
  if (!query) return url
  const parts: string[] = []
  for (const key of Object.keys(query)) {
    const value = query[key]
    if (value === undefined || value === null || value === '') continue
    parts.push(`${encodeURIComponent(key)}=${encodeURIComponent(String(value))}`)
  }
  if (!parts.length) return url
  return `${url}${url.includes('?') ? '&' : '?'}${parts.join('&')}`
}

/** 微信返回的原始响应（statusCode + 已尽力解析成对象的 body） */
interface RawResponse {
  status?: number
  payload: unknown
}

/** 单次发起请求，网络异常统一转成可重试的 ApiError */
async function rawRequest(path: string, method: HttpMethod, body: unknown, opts: RequestOptions): Promise<RawResponse> {
  const header: Record<string, string> = { Accept: 'application/json', ...opts.headers }
  const token = getToken()
  if (token) {
    header.Authorization = `Bearer ${token}`
  }
  if (method !== 'GET' && !opts.omitIdempotencyKey) {
    header['Idempotency-Key'] = opts.idempotencyKey ?? newIdempotencyKey()
  }
  if (method !== 'GET' && body !== undefined) {
    header['Content-Type'] = 'application/json'
  }
  try {
    const res = await Taro.request<unknown>({
      url: buildUrl(path, opts.query),
      method,
      header,
      timeout: REQUEST_TIMEOUT_MS,
      data: body === undefined ? undefined : JSON.stringify(body),
      dataType: 'json',
    })
    let payload: unknown = res.data
    // 少数情况下微信客户端不解析 JSON（响应头非 application/json），这里兜底解析一次
    if (typeof payload === 'string' && payload) {
      try {
        payload = JSON.parse(payload)
      } catch {
        /* 保留原始字符串，交给 parseEnvelope 处理 */
      }
    }
    return { status: res.statusCode, payload }
  } catch (err) {
    // request:fail timeout / request:fail 等：均为未抵达服务端的失败，幂等键可复用 → 可重试
    if (!opts.silent) {
      Taro.showToast({ title: NETWORK_RETRYABLE_MESSAGE, icon: 'none', duration: 2000 }).catch(() => undefined)
    }
    throw new ApiError(ErrorCode.NETWORK_ERROR, NETWORK_RETRYABLE_MESSAGE, {
      retryable: true,
      traceId: describeNetworkError(err),
    })
  }
}

/** 把微信失败对象里的 errMsg 放进 traceId 字段，便于日志排查但不污染提示文案 */
function describeNetworkError(err: unknown): string {
  if (err && typeof err === 'object') {
    const msg = (err as { errMsg?: string }).errMsg
    if (typeof msg === 'string') return msg
  }
  return String(err)
}

/**
 * 核心请求方法：
 * - 写操作在此处确定唯一幂等键，401 重放时复用，确保「重试不会重复提交」；
 * - 401/40100 触发一次静默重登后重放；仍失败则清会话跳登录页；
 * - `/v1/auth/**` 匿名认证端点不参与重登与跳登录页（否则递归）。
 */
export async function request<T>(method: HttpMethod, path: string, body?: unknown, opts: RequestOptions = {}): Promise<T> {
  const options: RequestOptions = { ...opts }
  if (method !== 'GET' && !options.omitIdempotencyKey && !options.idempotencyKey) {
    options.idempotencyKey = newIdempotencyKey()
  }
  // 该请求本身在建登录态（微信登录/绑定），401 只是「凭据无效」，不能再触发重登
  const anonymousAuth = path.startsWith(ANONYMOUS_AUTH_PREFIX)

  const first = await rawRequest(path, method, body, options)
  let outcome = parseEnvelope<T>(first.status, first.payload)
  if (outcome.ok) return outcome.data

  // 未认证：尝试静默重登一次后重放（FR-103：冷启动/长后台后的 token 过期对用户无感）
  if (outcome.unauthorized && !anonymousAuth) {
    const reauthenticated = await runSilentReauth()
    if (reauthenticated) {
      // 幂等键沿用 options.idempotencyKey：重放不会重复提交
      const retry = await rawRequest(path, method, body, options)
      outcome = parseEnvelope<T>(retry.status, retry.payload)
      if (outcome.ok) return outcome.data
    }
  }

  const error = outcome.error
  if ((isUnauthorized(first.status, error.code) || error.code === ErrorCode.UNAUTHORIZED) && !anonymousAuth) {
    // 重登后仍 401：清会话并回登录页，保证用户有明确出口
    redirectToLogin()
    if (!options.silent) {
      Taro.showToast({ title: SESSION_EXPIRED_MESSAGE, icon: 'none', duration: 2000 }).catch(() => undefined)
    }
    throw new ApiError(ErrorCode.UNAUTHORIZED, SESSION_EXPIRED_MESSAGE, {
      status: error.status,
      traceId: error.traceId,
      details: error.details,
    })
  }

  if (!options.silent) {
    Taro.showToast({ title: error.message || '请求失败', icon: 'none', duration: 2000 }).catch(() => undefined)
  }
  throw error
}

export function apiGet<T>(path: string, opts?: RequestOptions): Promise<T> {
  return request<T>('GET', path, undefined, opts ?? {})
}

export function apiPost<T>(path: string, body?: unknown, opts?: RequestOptions): Promise<T> {
  return request<T>('POST', path, body, opts ?? {})
}

export function apiPut<T>(path: string, body?: unknown, opts?: RequestOptions): Promise<T> {
  return request<T>('PUT', path, body, opts ?? {})
}

export function apiDelete<T>(path: string, opts?: RequestOptions): Promise<T> {
  return request<T>('DELETE', path, undefined, opts ?? {})
}

/**
 * 幂等键生成（re-export 自 core/uuid.ts，页面重试同一动作时请复用同一个值）。
 * 暴露在此处的原因：调用方只需依赖 http 一层即可满足「写操作必带 Idempotency-Key」的契约约束。
 */
export { newIdempotencyKey, uuidv4 } from './uuid'
