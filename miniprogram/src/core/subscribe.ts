/**
 * 订阅消息一次性授权封装（tasks.md T056 / spec FR-114、FR-115、FR-116）。
 *
 * 设计要点：
 * 1. 白名单事件 → 微信模板 ID 的映射来自配置中心（core/templates.ts，前端不硬编码模板 ID，
 *    登记票据时也不传 templateId——契约规定由服务端按 eventType 解析）；
 * 2. `wx.requestSubscribeMessage` 必须在用户点击等交互回调里调用（微信平台限制），
 *    所以本函数只在「关键动作成功后」的按钮回调链路里被调用；
 * 3. 用户拒绝/模板未配置/微信抑制调用 → 静默返回 false，**一切功能照常**（FR-115）；
 * 4. 授权成功后才 POST /v1/notify/subscriptions 登记票据；重复登记命中服务端 uk_dedupe 返回 409，
 *    视为「已订阅」，同样不提示失败（FR-116 幂等语义）。
 */
import Taro from '@tarojs/taro'
import { ApiError, ErrorCode } from './http'
import { getTemplateId } from './templates'
import { registerSubscription, type SubscribeEventType } from '../api/client'

/** 微信对单个模板的授权结果 */
type SubscribeTmplResult = 'accept' | 'reject' | 'ban' | 'filter'

/** requestSubscribeMessage 的成功返回值：模板 ID → 授权结果 */
type SubscribeMessageResult = Record<string, SubscribeTmplResult | string> & {
  errMsg?: string
  errCode?: number
}

/**
 * 调用微信订阅消息弹窗（TS 类型在部分 Taro 版本里对 tmplIds 校验较严，这里做一层薄封装）。
 * 失败（异常）与「用户拒绝」都归一化为 false，调用方无需分支。
 */
async function callRequestSubscribeMessage(tmplId: string): Promise<boolean> {
  const fn = Taro.requestSubscribeMessage as unknown as (
    options: { tmplIds: string[] }
  ) => Promise<SubscribeMessageResult>
  try {
    const res = await fn({ tmplIds: [tmplId] })
    return res?.[tmplId] === 'accept'
  } catch {
    // 常见：用户在设置里关闭了订阅消息总开关、或同一动作重复触发被微信抑制
    return false
  }
}

/** 订阅登记结果：accepted=用户是否同意；granted=票据是否登记成功（含「已存在」） */
export interface SubscribeOutcome {
  /** 用户在弹窗里点了一次同意 */
  accepted: boolean
  /** 服务端票据已就绪（新登记成功或幂等命中） */
  granted: boolean
  /** 面向用户的短句，仅在需要展示时使用（默认不弹） */
  message?: string
}

/**
 * 请求某个事件的一次性订阅授权并登记票据。
 *
 * @param eventType 白名单事件类型
 * @param bizRef    业务引用（lessonNo/orderNo 等），用于服务端去重与溯源
 * @param idemKey   幂等键；同一动作重试请复用（网络失败后「再试一次」不会重复提交）
 */
export async function requestSubscribe(
  eventType: SubscribeEventType,
  bizRef?: string,
  idemKey?: string
): Promise<SubscribeOutcome> {
  const tmplId = getTemplateId(eventType)
  if (!tmplId) {
    // 模板 ID 尚未由配置中心下发：静默跳过，不提示、不阻断业务（FR-115）
    return { accepted: false, granted: false, message: '该提醒暂未开启' }
  }

  const accepted = await callRequestSubscribeMessage(tmplId)
  if (!accepted) {
    return { accepted: false, granted: false }
  }

  try {
    await registerSubscription(eventType, bizRef, idemKey)
    return { accepted: true, granted: true, message: '已开启提醒' }
  } catch (err) {
    if (err instanceof ApiError) {
      // 同事件+同接收人+同业务引用已存在票据：uk_dedupe 命中（FR-116），按「已订阅」处理
      if (err.status === 409 && err.code !== ErrorCode.IDEM_CONFLICT) {
        return { accepted: true, granted: true, message: '已开启提醒' }
      }
      // 幂等冲突/其它业务错误都不影响主流程，只回传一句兜底文案
      return { accepted: true, granted: false, message: '提醒设置未同步，可在消息中心重试' }
    }
    return { accepted: true, granted: false, message: '提醒设置未同步，可在消息中心重试' }
  }
}

/**
 * 批量授权（微信单次最多 3 个模板）。返回每个事件的授权情况，调用方只用于埋点，
 * 任何失败都不允许阻断业务动作（FR-115）。
 */
export async function requestSubscribeMany(
  items: Array<{ eventType: SubscribeEventType; bizRef?: string }>
): Promise<Record<string, boolean>> {
  const out: Record<string, boolean> = {}
  for (const item of items.slice(0, 3)) {
    const outcome = await requestSubscribe(item.eventType, item.bizRef)
    out[item.eventType] = outcome.granted
  }
  return out
}
