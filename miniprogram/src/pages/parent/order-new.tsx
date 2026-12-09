/**
 * 购买课时包页（T035）：createOrder（幂等键由 core/http 自动注入，页面重试复用同一个键）。
 * 支付入口按 WECHAT_PAY_ENABLED 渲染：R1 合入闸门默认关闭时按钮置灰并提示回退路径；
 * 本页 MUST NOT 实现支付流程，也不调用 wechat-pay-params。
 */
import { useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { createOrder, type Order, type SubscribeEventType } from '../../api/client'
import { ApiError } from '../../core/http'
import { SUBSCRIBE_EVENT_LABELS } from '../../core/templates'
import { requestSubscribe } from '../../core/subscribe'
import { WECHAT_PAY_ENABLED } from '../../core/config'
import { buildPageUrl, openPage, readPageParams } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import EmptyState from '../../components/EmptyState'
import {
  cardStyle,
  cardTitleStyle,
  chipActiveStyle,
  chipStyle,
  errorBannerStyle,
  ghostButtonStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  successBannerStyle,
  textStyle,
  warnBannerStyle,
} from '../../components/ui'

const LESSON_OPTIONS = [1, 10, 20, 50]

const ORDER_STATUS_LABELS: Record<string, string> = {
  CREATED: '待支付',
  PAID: '已支付',
  IN_ESCROW: '托管中',
  PARTIALLY_CONSUMED: '部分消课',
  COMPLETED: '已完成',
  REFUNDING: '退款中',
  REFUNDED: '已退款',
  CLOSED: '已关闭',
}

const PAY_DISABLED_HINT = '暂未开放在线支付，可用既有网页端/客服完成支付'

function fenToYuan(fen: number | undefined): string {
  if (typeof fen !== 'number' || !Number.isFinite(fen)) return '-'
  return (fen / 100).toFixed(2)
}

export default function OrderNewPage() {
  const [params] = useState(() => readPageParams())
  const demandNo = params.demandNo ?? ''
  const teacherNo = params.teacherNo ?? ''
  const unitPriceFen = Number.parseInt(params.unitPrice ?? '', 10)

  const [packageLessons, setPackageLessons] = useState(10)
  const [creating, setCreating] = useState(false)
  const [error, setError] = useState('')
  const [order, setOrder] = useState<Order | null>(null)
  const [idemKey, setIdemKey] = useState(() => newIdempotencyKey())
  const [subscribing, setSubscribing] = useState(false)
  const [subscribeNote, setSubscribeNote] = useState('')
  const [subscribeKey, setSubscribeKey] = useState(() => newIdempotencyKey())

  if (!demandNo || !teacherNo) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>购买课时包</Text>
        <EmptyState
          title='缺少档案或教师信息'
          description='请先从匹配结果页选择一位教师，再进入课时包购买。'
          actionText='去匹配'
          onAction={() => openPage('/pages/parent/matching')}
        />
      </View>
    )
  }

  const hasPrice = Number.isFinite(unitPriceFen) && unitPriceFen > 0
  const totalAmount = hasPrice ? packageLessons * unitPriceFen : undefined

  async function submitOrder(): Promise<void> {
    setError('')
    if (!Number.isFinite(packageLessons) || packageLessons < 1 || packageLessons > 200) {
      setError('课时数需在 1–200 之间')
      return
    }
    setCreating(true)
    try {
      const created = await createOrder(
        {
          demandNo,
          teacherNo,
          packageLessons,
          expectedUnitPrice: hasPrice ? unitPriceFen : undefined,
        },
        idemKey
      )
      setOrder(created)
      Taro.showToast({ title: '订单已创建', icon: 'success' }).catch(() => undefined)
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        setIdemKey(newIdempotencyKey())
      }
      if (err instanceof ApiError && err.status === 409) {
        setError(`${err.message}（价格已变化或教师暂不可接单，请返回匹配结果重新进入）`)
      } else {
        setError(err instanceof Error ? err.message : '下单失败，请稍后重试')
      }
    } finally {
      setCreating(false)
    }
  }

  /** 支付入口：R1 闸门关闭时只提示回退路径；打开也不实现支付流程 */
  function handlePay(): void {
    if (!WECHAT_PAY_ENABLED) return
    Taro.showModal({
      title: '在线支付',
      content: '在线支付入口将在 R1 验证通过后开放。当前请先在既有网页端或联系客服完成支付。',
      confirmText: '知道了',
      showCancel: false,
    }).catch(() => undefined)
  }

  /** 下单成功后引导订阅课次相关提醒：模板缺失/拒绝只提示，不影响订单与履约（FR-115） */
  async function enableReminder(eventType: SubscribeEventType): Promise<void> {
    if (!order?.orderNo) return
    setSubscribeNote('')
    setSubscribing(true)
    try {
      const outcome = await requestSubscribe(eventType, order.orderNo, subscribeKey)
      if (outcome.granted) {
        setSubscribeKey(newIdempotencyKey())
        setSubscribeNote(`已开启${SUBSCRIBE_EVENT_LABELS[eventType]}。`)
      } else if (outcome.message) {
        setSubscribeNote(outcome.message)
      } else {
        setSubscribeNote('未开启提醒，不影响订单；可稍后在消息中心重试。')
      }
    } finally {
      setSubscribing(false)
    }
  }

  function startAnother(): void {
    setOrder(null)
    setError('')
    setIdemKey(newIdempotencyKey())
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>购买课时包</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        需求 {demandNo} · 教师 {teacherNo}
      </Text>

      {!order ? (
        <View style={cardStyle}>
          <Text style={cardTitleStyle}>选择课时数</Text>
          <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
            {LESSON_OPTIONS.map((count) => (
              <View
                key={count}
                style={packageLessons === count ? chipActiveStyle : chipStyle}
                onClick={() => setPackageLessons(count)}
              >
                <Text>{count} 课时</Text>
              </View>
            ))}
          </View>

          <View style={{ marginTop: '16rpx' }}>
            <Text style={textStyle}>
              单价：{hasPrice ? `¥${fenToYuan(unitPriceFen)}/课时` : '以服务端当前明码价格为准'}
            </Text>
            <Text style={textStyle}>预计总额：{typeof totalAmount === 'number' ? `¥${fenToYuan(totalAmount)}` : '-'}</Text>
            <Text style={mutedStyle}>
              托管说明：课时费支付后进入第三方托管账户，不直接打给教师；家长确认消课后平台于 T+1 结算给教师，
              未消课部分可申请退款。
            </Text>
          </View>

          {error ? (
            <View style={errorBannerStyle}>
              <Text>{error}</Text>
            </View>
          ) : null}

          <View style={{ marginTop: '24rpx' }}>
            <Button type='primary' disabled={creating} onClick={() => void submitOrder()}>
              {creating ? '创建订单中…' : '创建订单'}
            </Button>
          </View>
          <Text style={{ ...mutedStyle, marginTop: '16rpx' }}>
            网络失败可重试，不会重复下单（幂等键由客户端携带并复用）。
          </Text>
        </View>
      ) : (
        <View style={cardStyle}>
          <Text style={cardTitleStyle}>订单已创建</Text>
          <View style={successBannerStyle}>
            <Text>订单已创建，请按提示完成支付。</Text>
          </View>
          <Text style={textStyle}>订单编号：{order.orderNo ?? '-'}</Text>
          <Text style={textStyle}>订单状态：{ORDER_STATUS_LABELS[order.status ?? ''] ?? order.status ?? '-'}</Text>
          <Text style={textStyle}>
            课时包：{order.packageLessons ?? packageLessons} 课时 × ¥{fenToYuan(order.unitPrice ?? unitPriceFen)}
          </Text>
          <Text style={textStyle}>总额：¥{fenToYuan(order.totalAmount ?? totalAmount)}</Text>
          <Text style={textStyle}>平台服务费率：{((order.platformFeeBps ?? 0) / 100).toFixed(0)}%</Text>
          <Text style={mutedStyle}>托管流水号：{order.escrowTxnNo ?? '待支付入托管'}</Text>

          <View style={{ marginTop: '24rpx' }}>
            <Button type='primary' size='mini' disabled={!WECHAT_PAY_ENABLED} onClick={handlePay}>
              去支付
            </Button>
          </View>
          {!WECHAT_PAY_ENABLED ? (
            <View style={warnBannerStyle}>
              <Text>{PAY_DISABLED_HINT}</Text>
            </View>
          ) : (
            <View style={warnBannerStyle}>
              <Text>在线支付流程尚未上线，请先在既有网页端/客服完成支付。</Text>
            </View>
          )}

          <View style={{ marginTop: '20rpx' }}>
            <Button
              type='primary'
              size='mini'
              disabled={subscribing}
              style={{ marginRight: '20rpx' }}
              onClick={() => void enableReminder('LESSON_REMINDER')}
            >
              开启开课提醒
            </Button>
            <Button
              size='mini'
              style={ghostButtonStyle}
              disabled={subscribing}
              onClick={() => void enableReminder('CONFIRM_LESSON_NUDGE')}
            >
              开启确认消课提醒
            </Button>
            {subscribeNote ? <Text style={mutedStyle}>{subscribeNote}</Text> : null}
          </View>

          <View style={{ marginTop: '20rpx' }}>
            <Button
              size='mini'
              style={{ ...ghostButtonStyle, marginRight: '20rpx' }}
              onClick={() =>
                openPage(buildPageUrl('/pages/parent/order-detail', { orderNo: order.orderNo ?? '' }))
              }
            >
              查看订单详情
            </Button>
            <Button size='mini' style={ghostButtonStyle} onClick={startAnother}>
              再下一单
            </Button>
          </View>
        </View>
      )}
    </View>
  )
}
