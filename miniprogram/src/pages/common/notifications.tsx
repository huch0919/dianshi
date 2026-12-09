/**
 * 消息中心页（T057）：订阅记录、授权入口与应用内状态兜底。
 *
 * 设计约束（FR-115）：订阅消息是增强通道，不是唯一通道——本页用服务端票据与下发记录
 * 展示同一批状态，用户拒绝订阅或下发失败都不影响业务；所有失败态均给出重试/返回出口（SC-107）。
 */
import { useCallback, useEffect, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { listSubscriptions, type SubscribeEventType, type SubscribeGrantView } from '../../api/client'
import { SUBSCRIBE_EVENT_LABELS, SUBSCRIBE_EVENT_TYPES } from '../../core/templates'
import { requestSubscribe } from '../../core/subscribe'
import { backHome, requireSession } from '../../core/page'
import EmptyState from '../../components/EmptyState'
import ErrorState from '../../components/ErrorState'
import {
  badgeStyle,
  cardStyle,
  cardTitleStyle,
  ghostButtonStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  successBannerStyle,
  textStyle,
} from '../../components/ui'

const STATUS_LABELS: Record<string, string> = {
  PENDING: '待下发',
  SENT: '已下发',
  FAILED: '下发失败',
  EXPIRED: '已过期',
}

const EVENT_DESC: Record<SubscribeEventType, string> = {
  LESSON_REMINDER: '试课或正式课开始前提醒一次，避免错过上课时间。',
  CONFIRM_LESSON_NUDGE: '课次结束后提醒确认消课，超时未确认将进入平台仲裁。',
  VERIFY_RESULT: '入驻资质审核完成（通过/驳回）时通知一次。',
  REFUND_PROGRESS: '退款受理、退款到账等关键进展各通知一次。',
}

function formatDateTime(value: string | null | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

export default function NotificationsPage() {
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [grants, setGrants] = useState<SubscribeGrantView[]>([])
  const [note, setNote] = useState('')
  const [pendingEvent, setPendingEvent] = useState<SubscribeEventType | ''>('')

  const load = useCallback(async () => {
    setLoading(true)
    setError('')
    try {
      const list = await listSubscriptions()
      setGrants(list.items ?? [])
    } catch (err) {
      setGrants([])
      setError(err instanceof Error ? err.message : '消息记录加载失败，请稍后重试')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    if (!requireSession()) return
    void load()
  }, [load])

  /** 授权入口：用户点击后请求一次性订阅；模板未配置/拒绝都只给一句提示，不影响功能 */
  const enableSubscribe = useCallback(async (eventType: SubscribeEventType) => {
    setNote('')
    setPendingEvent(eventType)
    try {
      const outcome = await requestSubscribe(eventType)
      if (outcome.granted) {
        setNote(`已开启${SUBSCRIBE_EVENT_LABELS[eventType]}。`)
        await load()
      } else if (outcome.message) {
        setNote(outcome.message)
      } else {
        setNote('未开启该提醒；课次与订单状态仍可在对应页面查看。')
      }
    } finally {
      setPendingEvent('')
    }
  }, [load])

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>消息中心</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        微信服务通知为一次性授权，每次开启对应一类提醒；未开启或下发失败时，业务状态仍可在订单、
        课次与账号页面查看。
      </Text>

      {note ? (
        <View style={successBannerStyle}>
          <Text>{note}</Text>
        </View>
      ) : null}

      <Text style={cardTitleStyle}>提醒开关</Text>
      {SUBSCRIBE_EVENT_TYPES.map((eventType) => (
        <View key={eventType} style={cardStyle}>
          <Text style={{ ...textStyle, fontWeight: 600 }}>{SUBSCRIBE_EVENT_LABELS[eventType]}</Text>
          <Text style={mutedStyle}>{EVENT_DESC[eventType]}</Text>
          <Button
            type='primary'
            size='mini'
            style={{ marginTop: '16rpx' }}
            disabled={pendingEvent === eventType}
            onClick={() => void enableSubscribe(eventType)}
          >
            {pendingEvent === eventType ? '请求中…' : '开启提醒'}
          </Button>
        </View>
      ))}

      <Text style={{ ...cardTitleStyle, marginTop: '12rpx' }}>订阅与下发记录</Text>

      {loading ? (
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载消息记录…</Text>
        </View>
      ) : null}

      {!loading && error ? (
        <ErrorState title='消息记录加载失败' description={error} actionText='重试' onAction={load} />
      ) : null}

      {!loading && !error && grants.length === 0 ? (
        <EmptyState
          title='暂无消息记录'
          description='完成试课、购课或提交评价后，可在此查看订阅授权与下发结果。'
          actionText='返回首页'
          onAction={backHome}
        />
      ) : null}

      {!loading && !error && grants.length > 0
        ? grants.map((grant, index) => (
            <View key={grant.grantNo ?? `${grant.eventType}-${index}`} style={cardStyle}>
              <View style={{ display: 'flex', flexDirection: 'row', justifyContent: 'space-between' }}>
                <Text style={{ ...textStyle, fontWeight: 600 }}>
                  {grant.eventType ? SUBSCRIBE_EVENT_LABELS[grant.eventType] : '订阅提醒'}
                </Text>
                <Text style={badgeStyle}>{STATUS_LABELS[grant.status ?? ''] ?? grant.status ?? '-'}</Text>
              </View>
              <Text style={mutedStyle}>业务引用：{grant.bizRef ?? '-'}</Text>
              <Text style={mutedStyle}>登记时间：{formatDateTime(grant.createdAt)}</Text>
              <Text style={mutedStyle}>下发时间：{formatDateTime(grant.sentAt)}</Text>
            </View>
          ))
        : null}

      <Button
        size='mini'
        style={ghostButtonStyle}
        onClick={() => Taro.navigateBack().catch(() => backHome())}
      >
        返回上一页
      </Button>
    </View>
  )
}
