/**
 * 统一 fetch 封装：
 * - baseURL 取 VITE_API_BASE ?? '/api'（vite dev 通过 /api 代理转发到后端）
 * - 自动携带 Authorization: Bearer <token>（localStorage 'dianshi.token'）
 * - POST/PUT 自动生成 Idempotency-Key（crypto.randomUUID），可经 opts 覆盖
 * - 后端所有响应包装为 ApiResult {code, message, traceId, data}，code !== 0 抛 ApiError
 * - VITE_USE_MOCK === '1' 时路由到内存 mock 实现（mockTeacherBackend）
 */
import { handleMockRequest } from './mockTeacherBackend'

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

  constructor(code: number, message: string, options?: { status?: number; traceId?: string }) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.status = options?.status
    this.traceId = options?.traceId
  }
}

export const USE_MOCK: boolean = String(import.meta.env.VITE_USE_MOCK ?? '') === '1'

const BASE_URL: string = import.meta.env.VITE_API_BASE ?? '/api'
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

function unwrap<T>(status: number, envelope: ApiResult<T>): T {
  if (envelope.code !== 0) {
    throw new ApiError(envelope.code, envelope.message, { status, traceId: envelope.traceId })
  }
  return envelope.data
}

async function request<T>(method: HttpMethod, path: string, body?: unknown, opts?: RequestOptions): Promise<T> {
  if (USE_MOCK) {
    const res = handleMockRequest(method, path, body)
    return unwrap<T>(res.status, res.body as ApiResult<T>)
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

  let envelope: ApiResult<T> | null = null
  try {
    envelope = (await res.json()) as ApiResult<T>
  } catch {
    envelope = null
  }
  if (envelope && typeof envelope.code === 'number') {
    return unwrap<T>(res.status, envelope)
  }
  throw new ApiError(res.status, res.statusText || '请求失败', { status: res.status })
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
