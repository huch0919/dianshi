/**
 * 统一 fetch 封装：
 * - baseURL 取 VITE_API_BASE ?? '/api'（vite dev 通过 /api 代理转发到后端）
 * - 自动携带 Authorization: Bearer <token>（localStorage 'dianshi.token'）
 * - POST/PUT 自动生成 Idempotency-Key（crypto.randomUUID），可经 opts 覆盖
 * - 成功响应包装为 ApiResult {code, message, traceId, data}，code !== 0 抛 ApiError；
 *   错误体若为契约 Error 结构（code 为字符串，如 createMatch 409 的 INSUFFICIENT_TEACHERS），
 *   附加字段（如 insufficientReason/relaxable）解析到 ApiError.details
 * - VITE_USE_MOCK === '1' 时按路径路由到内存 mock 实现（/v1/teacher/* → 教师端，其余 → 家长端）
 */
import { handleMockRequest } from './mockTeacherBackend'
import { handleMockRequest as handleParentMockRequest } from './mockParentBackend'
import { handleOpsMockRequest } from './mockOpsBackend'

export interface ApiResult<T> {
  code: number
  message: string
  traceId?: string
  data: T
}

export class ApiError extends Error {
  readonly code: number
  readonly status?: number
  readonly traceId?: string
  /**
   * 错误响应体中除 code/message/traceId 外的剩余字段，
   * 如 InsufficientTeachers 的 insufficientReason / relaxable。
   * 纯 code/message/traceId(/data) 的错误体该字段为 undefined，既有 catch 逻辑不受影响。
   */
  readonly details?: Record<string, unknown>

  constructor(
    code: number,
    message: string,
    options?: { status?: number; traceId?: string; details?: Record<string, unknown> }
  ) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.status = options?.status
    this.traceId = options?.traceId
    this.details = options?.details
  }
}

export const USE_MOCK: boolean = String(import.meta.env.VITE_USE_MOCK ?? '') === '1'

const BASE_URL: string = import.meta.env.VITE_API_BASE ?? (import.meta.env.PROD ? '' : '/api')
const TOKEN_KEY = 'dianshi.token'

export function getToken(): string | null {
  return localStorage.getItem(TOKEN_KEY)
}

export function setToken(token: string): void {
  localStorage.setItem(TOKEN_KEY, token)
}

export function clearToken(): void {
  localStorage.removeItem(TOKEN_KEY)
}

export interface RequestOptions {
  /** 覆盖自动生成的 Idempotency-Key（POST/PUT 生效） */
  idempotencyKey?: string
  /** 额外请求头 */
  headers?: Record<string, string>
}

type HttpMethod = 'GET' | 'POST' | 'PUT'

/** 提取错误体中除 code/message/traceId（与 ApiResult 包装的 data）外的剩余字段 */
function extractErrorDetails(body: Record<string, unknown>): Record<string, unknown> | undefined {
  const details: Record<string, unknown> = {}
  for (const [key, value] of Object.entries(body)) {
    if (key === 'code' || key === 'message' || key === 'traceId' || key === 'data') continue
    details[key] = value
  }
  return Object.keys(details).length > 0 ? details : undefined
}

/** 统一解析响应体：ApiResult 包装（code 为数字）或契约 Error 结构（code 为字符串） */
function parseEnvelope<T>(status: number, payload: unknown, fallbackMessage = '请求失败'): T {
  if (payload && typeof payload === 'object' && typeof (payload as ApiResult<T>).code === 'number') {
    const envelope = payload as ApiResult<T>
    if (envelope.code !== 0) {
      throw new ApiError(envelope.code, envelope.message, {
        status,
        traceId: envelope.traceId,
        details: extractErrorDetails(envelope as unknown as Record<string, unknown>)
      })
    }
    return envelope.data
  }
  if (payload && typeof payload === 'object') {
    const body = payload as Record<string, unknown>
    // 2xx 且非 ApiResult 包装：视为裸成功响应体（如 POST /v1/auth/token 返回 {token,...}），直接返回
    if (status >= 200 && status < 300 && typeof body.code !== 'string') {
      return payload as T
    }
    // 契约 Error 结构（如 InsufficientTeachers）：code 为字符串错误码，
    // ApiError.code 取 HTTP 状态码，附加字段并入 details
    const message = typeof body.message === 'string' && body.message ? body.message : fallbackMessage
    const traceId = typeof body.traceId === 'string' ? body.traceId : undefined
    throw new ApiError(status, message, { status, traceId, details: extractErrorDetails(body) })
  }
  throw new ApiError(status, fallbackMessage, { status })
}

async function request<T>(method: HttpMethod, path: string, body?: unknown, opts?: RequestOptions): Promise<T> {
  if (USE_MOCK) {
    const res = path.startsWith('/v1/ops/')
      ? handleOpsMockRequest(method, path, body)
      : path.startsWith('/v1/teacher/')
        ? handleMockRequest(method, path, body)
        : handleParentMockRequest(method, path, body)
    return parseEnvelope<T>(res.status, res.body)
  }

  const headers: Record<string, string> = { Accept: 'application/json', ...opts?.headers }
  const token = getToken()
  if (token) {
    headers.Authorization = `Bearer ${token}`
  }
  if (method === 'POST' || method === 'PUT') {
    headers['Content-Type'] = 'application/json'
    headers['Idempotency-Key'] = opts?.idempotencyKey ?? crypto.randomUUID()
  }

  const res = await fetch(`${BASE_URL}${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body)
  })

  let payload: unknown = null
  try {
    payload = await res.json()
  } catch {
    payload = null
  }
  return parseEnvelope<T>(res.status, payload, res.statusText || '请求失败')
}

export function apiGet<T>(path: string, opts?: RequestOptions): Promise<T> {
  return request<T>('GET', path, undefined, opts)
}

export function apiPost<T>(path: string, body?: unknown, opts?: RequestOptions): Promise<T> {
  return request<T>('POST', path, body, opts)
}

export function apiPut<T>(path: string, body?: unknown, opts?: RequestOptions): Promise<T> {
  return request<T>('PUT', path, body, opts)
}
