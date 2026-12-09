/**
 * 崩溃/白屏埋点（T077，SC-107）。
 *
 * 目标：会话级错误可观测，用于监控「崩溃/白屏会话占比 ≤0.5%」的告警阈值。
 * - 上报端点由构建期 `TARO_APP_TELEMETRY_URL` 注入；未配置时只保留内存环形缓冲与本地日志，
 *   MUST NOT 因埋点失败影响任何业务请求（全部静默）；
 * - 每次运行生成 sessionId，页面崩溃/未捕获异常/渲染错误统一携带，便于换算会话占比；
 * - 上报体为最小字段（会话、页面、错误类型、摘要），不采集手机号、姓名、位置等个人信息。
 */
import Taro from '@tarojs/taro'
import { newIdempotencyKey } from './uuid'

export type TelemetryKind = 'ERROR' | 'UNHANDLED_REJECTION' | 'RENDER_ERROR' | 'BLANK_SCREEN'

export interface TelemetryEvent {
  sessionId: string
  kind: TelemetryKind
  page: string
  message: string
  at: string
}

const TELEMETRY_URL: string = process.env.TARO_APP_TELEMETRY_URL || ''
const SESSION_ID = newIdempotencyKey()
const BUFFER_LIMIT = 20
const buffer: TelemetryEvent[] = []

/** 当前页面路径（取不到时返回 unknown，不抛错） */
function currentPage(): string {
  try {
    const path = Taro.getCurrentInstance()?.router?.path
    return path ? `/${path}` : 'unknown'
  } catch {
    return 'unknown'
  }
}

/** 记录一条埋点：本地缓冲 + 可选上报；任何异常都静默 */
export function reportTelemetry(kind: TelemetryKind, message: string, page?: string): void {
  const event: TelemetryEvent = {
    sessionId: SESSION_ID,
    kind,
    page: page ?? currentPage(),
    message: message.slice(0, 300),
    at: new Date().toISOString(),
  }
  buffer.push(event)
  if (buffer.length > BUFFER_LIMIT) {
    buffer.shift()
  }
  // eslint-disable-next-line no-console
  console.warn('[telemetry]', event.kind, event.page, event.message)
  if (!TELEMETRY_URL) {
    return
  }
  void Taro.request({
    url: TELEMETRY_URL,
    method: 'POST',
    data: event,
    timeout: 3000,
  }).catch(() => undefined)
}

/** 读取最近埋点（调试面板/自检用） */
export function recentTelemetry(): TelemetryEvent[] {
  return [...buffer]
}

/** 注册全局错误监听；基础库不支持时静默跳过 */
export function installTelemetry(): void {
  const taro = Taro as unknown as {
    onError?: (handler: (error: string) => void) => void
    onUnhandledRejection?: (handler: (res: { reason?: unknown }) => void) => void
  }
  try {
    taro.onError?.((error) => reportTelemetry('ERROR', String(error)))
    taro.onUnhandledRejection?.((res) =>
      reportTelemetry('UNHANDLED_REJECTION', String(res?.reason ?? 'unknown'))
    )
  } catch {
    // 旧基础库无对应 API：不影响运行
  }
}
