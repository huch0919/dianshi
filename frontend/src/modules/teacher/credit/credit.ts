/**
 * 教师信用页纯逻辑（T072，FR-026/FR-027）：
 * 把积分来源事件映射为可读行，把兑换记录/可兑换权益整理为展示结构。
 * 与 mock 冒烟共享，不依赖浏览器 API。
 */
import type { CreditItemType, CreditRedemption, CreditRedemptionList, CreditSourceEvent } from '../../../shared/api/teacherApi'

/** 权益类型 → 中文标签。 */
export const CREDIT_ITEM_LABELS: Record<CreditItemType, string> = {
  EXPOSURE_QUOTA: '曝光配额',
  PRIORITY_BOOST: '派单优先级',
  FEE_TIER: '费率档位'
}

/** 积分事件类型 → 中文标签。 */
const EVENT_LABELS: Record<string, string> = {
  LESSON_DONE: '完成课次',
  RENEWAL: '课时续费',
  REVIEW_GOOD: '好评奖励',
  REVIEW_BAD: '差评扣减',
  NO_SHOW: '爽约扣减',
  COMPLAINT: '投诉扣减',
  ADJUST: '人工调整'
}

export interface CreditSourceView {
  eventType: string
  label: string
  sourceNo: string
  delta: number
  occurredAt: string
}

/** 每笔积分来源：事件类型 → 可读标签，保留来源单据号与增减分值。 */
export function buildCreditSources(events: CreditSourceEvent[]): CreditSourceView[] {
  return events.map((event) => ({
    eventType: event.eventType,
    label: EVENT_LABELS[event.eventType] ?? event.eventType,
    sourceNo: event.sourceNo,
    delta: event.delta,
    occurredAt: event.occurredAt
  }))
}

export function creditItemLabel(itemType: CreditItemType): string {
  return CREDIT_ITEM_LABELS[itemType] ?? itemType
}

/** 当前可用积分是否足够兑换某权益。 */
export function canRedeem(list: CreditRedemptionList, itemType: CreditItemType): boolean {
  const item = list.items.find((entry) => entry.itemType === itemType)
  return item !== undefined && list.availablePoints >= item.costPoints
}

/** 是否已有同类权益生效中（生效期内重复兑换应禁用按钮）。 */
export function hasActiveItem(history: CreditRedemption[], itemType: CreditItemType): boolean {
  return history.some((item) => item.itemType === itemType && item.status === 'APPLIED')
}

/** 兑换按钮是否可用：积分足够且无同类生效权益。 */
export function redeemable(list: CreditRedemptionList, itemType: CreditItemType): boolean {
  return canRedeem(list, itemType) && !hasActiveItem(list.history, itemType)
}
