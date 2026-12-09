/**
 * 订阅消息模板 ID 占位映射（tasks.md T056 的前置常量文件）。
 *
 * 红线（contracts/mobile-api.yaml → POST /v1/notify/subscriptions）：
 * 「`templateId` MUST 由服务端按 `eventType` 从配置解析，客户端 MUST NOT 传入模板 ID」。
 * 因此本文件**不写任何真实模板 ID**：
 * - 前端调用 `wx.requestSubscribeMessage` 所需的模板 ID 属微信侧公开标识（不是密钥），
 *   由配置中心下发后，通过 `setTemplateIds()` 在运行时注入（app 启动或运营开关接口拉取）；
 * - 未注入时 core/subscribe.ts 会静默跳过订阅引导，业务流程照常推进
 *   （FR-115：消息是增强，不是唯一通道；应用内状态页兜底见 T057）。
 */
import type { SubscribeEventType } from '../api/client'

/** 订阅事件白名单（与契约 SubscribeEventType 枚举、运营文案一一对应） */
export const SUBSCRIBE_EVENT_TYPES: SubscribeEventType[] = [
  'LESSON_REMINDER',
  'CONFIRM_LESSON_NUDGE',
  'VERIFY_RESULT',
  'REFUND_PROGRESS',
]

/** 事件的中文说明，用于订阅引导文案与「消息中心」页展示 */
export const SUBSCRIBE_EVENT_LABELS: Record<SubscribeEventType, string> = {
  LESSON_REMINDER: '开课提醒',
  CONFIRM_LESSON_NUDGE: '确认消课提醒',
  VERIFY_RESULT: '审核结果通知',
  REFUND_PROGRESS: '退款进展通知',
}

/** 占位映射：模板 ID 来自配置中心，仓库内恒为空对象（不得硬编码、不得入仓） */
const TEMPLATE_IDS: Partial<Record<SubscribeEventType, string>> = {}

/** 运行时注入模板 ID（配置中心/服务端下发后调用；整体覆盖，避免残留旧值） */
export function setTemplateIds(map: Partial<Record<SubscribeEventType, string>>): void {
  for (const key of SUBSCRIBE_EVENT_TYPES) {
    const value = map[key]
    if (value) {
      TEMPLATE_IDS[key] = value
    } else {
      delete TEMPLATE_IDS[key]
    }
  }
}

/** 读取某事件的微信模板 ID；未配置返回 null */
export function getTemplateId(eventType: SubscribeEventType): string | null {
  return TEMPLATE_IDS[eventType] ?? null
}

/** 当前已配置的模板 ID 快照（仅用于调试面板/自检输出） */
export function snapshotTemplateIds(): Partial<Record<SubscribeEventType, string>> {
  return { ...TEMPLATE_IDS }
}
