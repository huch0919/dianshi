/**
 * 定位能力的安全封装（tasks.md T050 / spec FR-112、FR-117、FR-119、US4-AC4）。
 *
 * 契约与降级设计：
 * - 用户拒绝授权、系统定位关闭、调用失败等一律返回 null，**不抛错**，
 *   调用方（教师打卡 T051、行程 T067）拿到 null 后降级为「手动确认」路径；
 * - 打卡降级对应服务端 `POST /v1/teacher/lessons/{lessonNo}/checkin-manual`
 *   （写 safety_event，latitude/longitude 为 NULL，source=MANUAL_CONFIRM，不伪装成有定位打卡）；
 * - 行程上报为**节点式**（出发/到达/手动更新），MUST NOT 使用 onLocationChange 持续后台采集
 *   （plan「被拒绝的复杂度」+ spec Out of Scope）。
 */
import Taro from '@tarojs/taro'

/** 一次定位结果（WGS-84 口径与后端 safety_event / trip_point 一致） */
export interface SafeLocation {
  /** 纬度 */
  latitude: number
  /** 经度 */
  longitude: number
  /** 定位精度（米），微信侧可能不返回 */
  accuracyM: number | null
  /** 采集时间（ISO 8601，本地时区），上报为 trip_point.recordedAt */
  recordedAt: string
}

/** 无法取得定位的原因，供页面决定提示文案 */
export type LocationFailure = 'DENIED' | 'UNAVAILABLE' | 'TIMEOUT' | 'ERROR'

/** 定位失败详情（仅用于日志与文案，业务判定只看 null） */
export interface LocationFailureInfo {
  failure: LocationFailure
  message: string
}

/** 最近一次失败原因（页面读取用于呈现「为什么需要你手动确认」） */
let lastFailure: LocationFailureInfo | null = null

/** 读取最近一次定位失败信息（无失败为 null） */
export function getLastLocationFailure(): LocationFailureInfo | null {
  return lastFailure
}

/** 按微信 errMsg 归类失败原因 */
function classifyFailure(errMsg: string): LocationFailureInfo {
  const text = errMsg || ''
  if (text.includes('auth deny') || text.includes('auth denied') || text.includes('authorize')) {
    return { failure: 'DENIED', message: '未授权位置权限，已降级为手动确认' }
  }
  if (text.includes('timeout')) {
    return { failure: 'TIMEOUT', message: '定位超时，可重试或改为手动确认' }
  }
  if (text.includes('system') || text.includes('location')) {
    return { failure: 'UNAVAILABLE', message: '系统定位不可用，已降级为手动确认' }
  }
  return { failure: 'ERROR', message: '定位失败，可重试或改为手动确认' }
}

/**
 * 取一次位置；任何异常都返回 null（调用方 MUST NOT 因为 null 而中断履约流程）。
 *
 * @param highAccuracy 是否请求高精定位（打卡建议 true，行程手动更新可用 false）
 */
export async function getLocationSafely(highAccuracy = false): Promise<SafeLocation | null> {
  lastFailure = null
  try {
    const res = await Taro.getLocation({ type: 'gcj02', isHighAccuracy: highAccuracy })
    if (typeof res?.latitude !== 'number' || typeof res?.longitude !== 'number') {
      lastFailure = { failure: 'UNAVAILABLE', message: '定位结果异常，可重试或改为手动确认' }
      return null
    }
    return {
      latitude: res.latitude,
      longitude: res.longitude,
      accuracyM: typeof res.accuracy === 'number' ? Math.round(res.accuracy) : null,
      recordedAt: new Date().toISOString(),
    }
  } catch (err) {
    const errMsg =
      err && typeof err === 'object' ? String((err as { errMsg?: string }).errMsg ?? '') : String(err ?? '')
    lastFailure = classifyFailure(errMsg)
    return null
  }
}

/** 是否已授予位置权限；未授予时页面应先引导 openSetting，再降级手动确认 */
export async function hasLocationAuth(): Promise<boolean> {
  try {
    const setting = await Taro.getSetting()
    return setting?.authSetting?.['scope.userLocation'] === true
  } catch {
    return false
  }
}

/**
 * 打开系统设置页请求位置权限（用户主动点击后调用）。
 * 返回最终是否授权；拒绝授权**不阻断**任何业务流程（FR-112/FR-119）。
 */
export async function requestLocationAuth(): Promise<boolean> {
  try {
    const setting = await Taro.openSetting()
    return setting?.authSetting?.['scope.userLocation'] === true
  } catch {
    return false
  }
}
