/**
 * 订单详情页（T036）：订单/课次进度 + 托管余额 + 确认消课 + 按规则申请退款。
 * 确认消课幂等（幂等键复用）；退款仅未消课部分，3 个工作日内原路退回。
 */
import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Text, Textarea, View } from '@tarojs/components'
import { confirmLesson, getOrderDetail, requestOrderRefund, type Lesson, type OrderDetail, type Refund } from '../../api/client'
import type { OrderRefundReason } from '../../api/client'
import { ApiError } from '../../core/http'
import { SUBSCRIBE_EVENT_LABELS } from '../../core/templates'
import { requestSubscribe } from '../../core/subscribe'
import { buildPageUrl, openPage, readPageParams, requireSession } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import EmptyState from '../../components/EmptyState'
import ErrorState from '../../components/ErrorState'
import {
  badgeStyle,
  cardStyle,
  cardTitleStyle,
  chipActiveStyle,
  chipStyle,
  errorBannerStyle,
  ghostButtonStyle,
  labelStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  successBannerStyle,
  textareaStyle,
  textStyle,
} from '../../components/ui'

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

const LESSON_STATUS_LABELS: Record<string, string> = {
  SCHEDULED: '已排课',
  STARTED: '上课中',
  FINISHED: '已完课',
  PENDING_CONFIRM: '待确认',
  CONFIRMED: '已确认',
  PENDING_ARBITRATION: '待仲裁',
  SETTLED: '已结算',
  CANCELED: '已取消',
}

const REFUND_REASONS: { value: OrderRefundReason; label: string }[] = [
  { value: 'SWITCH_TEACHER', label: '更换教师' },
  { value: 'SCHEDULE_CONFLICT', label: '时间冲突' },
  { value: 'EFFECT', label: '效果不满意' },
  { value: 'OTHER', label: '其他原因' },
]

function fenToYuan(fen: number | undefined): string {
  if (typeof fen !== 'number' || !Number.isFinite(fen)) return '-'
  return (fen / 100).toFixed(2)
}

function formatDateTime(value: string | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

export default function OrderDetailPage() {
  const [params] = useState(() => readPageParams())
  const orderNo = params.orderNo ?? ''

  const [loading, setLoading] = useState(true)
  const [pageError, setPageError] = useState('')
  const [detail, setDetail] = useState<OrderDetail | null>(null)

  const [confirmingLessonNo, setConfirmingLessonNo] = useState('')
  const [confirmTip, setConfirmTip] = useState('')
  const [confirmError, setConfirmError] = useState('')
  const confirmKeysRef = useRef<Record<string, string>>({})

  const [refundReason, setRefundReason] = useState<OrderRefundReason>('SCHEDULE_CONFLICT')
  const [refundNote, setRefundNote] = useState('')
  const [refunding, setRefunding] = useState(false)
  const [refundError, setRefundError] = useState('')
  const [refundResult, setRefundResult] = useState<Refund | null>(null)
  const [refundKey, setRefundKey] = useState(() => newIdempotencyKey())
  const [subscribing, setSubscribing] = useState(false)
  const [subscribeNote, setSubscribeNote] = useState('')
  const [subscribeKey, setSubscribeKey] = useState(() => newIdempotencyKey())

  const load = useCallback(async () => {
    setLoading(true)
    setPageError('')
    try {
      setDetail(await getOrderDetail(orderNo))
    } catch (err) {
      setPageError(err instanceof Error ? err.message : '订单加载失败，请稍后重试')
    } finally {
      setLoading(false)
    }
  }, [orderNo])

  useEffect(() => {
    if (!requireSession()) return
    if (!orderNo) {
      setLoading(false)
      return
    }
    void load()
  }, [load, orderNo])

  if (!orderNo) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>订单详情</Text>
        <EmptyState
          title='缺少订单编号'
          description='请从购买课时包页面创建订单后进入订单详情。'
          actionText='去购买课时包'
          onAction={() => openPage('/pages/parent/order-new')}
        />
      </View>
    )
  }

  /** 同一课次重试复用同一幂等键，重复确认不会重复结算 */
  function keyForLesson(lessonNo: string): string {
    const cached = confirmKeysRef.current[lessonNo]
    if (cached) return cached
    const key = newIdempotencyKey()
    confirmKeysRef.current[lessonNo] = key
    return key
  }

  async function onConfirm(lesson: Lesson): Promise<void> {
    const lessonNo = lesson.lessonNo
    if (!lessonNo) return
    setConfirmTip('')
    setConfirmError('')
    if (lesson.status && lesson.status !== 'PENDING_CONFIRM') {
      setConfirmTip('该课次已确认，无需重复确认')
      return
    }
    setConfirmingLessonNo(lessonNo)
    try {
      await confirmLesson(orderNo, lessonNo, keyForLesson(lessonNo))
      delete confirmKeysRef.current[lessonNo]
      setConfirmTip(`第 ${lesson.seqNo ?? '-'} 节已确认消课，平台将于 T+1 结算给教师。`)
      await load()
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        delete confirmKeysRef.current[lessonNo]
      }
      setConfirmError(err instanceof Error ? err.message : '确认失败，请稍后重试')
    } finally {
      setConfirmingLessonNo('')
    }
  }

  async function submitRefund(): Promise<void> {
    setRefundError('')
    setRefunding(true)
    try {
      const result = await requestOrderRefund(
        orderNo,
        { reasonCode: refundReason, note: refundNote.trim() || undefined },
        refundKey
      )
      setRefundResult(result)
      setRefundNote('')
      setRefundKey(newIdempotencyKey())
      await load()
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        setRefundKey(newIdempotencyKey())
      }
      setRefundError(err instanceof Error ? err.message : '退费申请失败，请稍后重试')
    } finally {
      setRefunding(false)
    }
  }

  /** 退款受理后引导订阅退款进展：模板缺失/拒绝只提示，不影响退款流程（FR-115） */
  async function enableRefundReminder(): Promise<void> {
    setSubscribeNote('')
    setSubscribing(true)
    try {
      const outcome = await requestSubscribe('REFUND_PROGRESS', orderNo, subscribeKey)
      if (outcome.granted) {
        setSubscribeKey(newIdempotencyKey())
        setSubscribeNote(`已开启${SUBSCRIBE_EVENT_LABELS.REFUND_PROGRESS}。`)
      } else if (outcome.message) {
        setSubscribeNote(outcome.message)
      } else {
        setSubscribeNote('未开启退款进展提醒，不影响退款受理；可稍后在消息中心重试。')
      }
    } finally {
      setSubscribing(false)
    }
  }

  const lessons = detail?.lessons ?? []
  const remainingLessons = detail?.remainingLessons ?? 0
  const escrowBalance = remainingLessons * (detail?.unitPrice ?? 0)
  const refundable = detail !== null && detail.status !== 'REFUNDED' && remainingLessons > 0

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>订单详情</Text>

      {loading ? (
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载订单…</Text>
        </View>
      ) : null}

      {!loading && pageError ? (
        <ErrorState title='订单加载失败' description={pageError} actionText='重试' onAction={load} />
      ) : null}

      {!loading && !pageError && detail ? (
        <View>
          <View style={cardStyle}>
            <View style={{ display: 'flex', flexDirection: 'row', justifyContent: 'space-between' }}>
              <Text style={{ ...textStyle, fontWeight: 600, fontSize: '32rpx' }}>订单 {detail.orderNo ?? orderNo}</Text>
              <Text style={badgeStyle}>{ORDER_STATUS_LABELS[detail.status ?? ''] ?? detail.status ?? '-'}</Text>
            </View>
            <Text style={textStyle}>
              课时包：{detail.packageLessons ?? '-'} 课时 × ¥{fenToYuan(detail.unitPrice)}
            </Text>
            <Text style={textStyle}>总额：¥{fenToYuan(detail.totalAmount)}</Text>
            <Text style={textStyle}>平台服务费率：{((detail.platformFeeBps ?? 0) / 100).toFixed(0)}%</Text>
            <Text style={mutedStyle}>托管流水号：{detail.escrowTxnNo ?? '待支付入托管'}</Text>
          </View>

          <View style={{ ...cardStyle, backgroundColor: '#f4f8ff' }}>
            <Text style={cardTitleStyle}>进度与托管余额</Text>
            <Text style={textStyle}>已消课：{detail.consumedLessons ?? 0} 课时</Text>
            <Text style={textStyle}>待仲裁：{detail.pendingArbitrationLessons ?? 0} 课时</Text>
            <Text style={textStyle}>剩余课时（可退）：{remainingLessons} 课时</Text>
            <Text style={{ ...textStyle, color: '#165dff', fontWeight: 600 }}>
              托管余额（未消课）：¥{fenToYuan(escrowBalance)}
            </Text>
            <Text style={mutedStyle}>资金在第三方托管账户，按家长确认消课 T+1 结算给教师。</Text>
          </View>

          <View style={cardStyle}>
            <Text style={cardTitleStyle}>课次列表</Text>
            {confirmTip ? (
              <View style={successBannerStyle}>
                <Text>{confirmTip}</Text>
              </View>
            ) : null}
            {confirmError ? (
              <View style={errorBannerStyle}>
                <Text>{confirmError}</Text>
              </View>
            ) : null}

            {lessons.length === 0 ? (
              <Text style={mutedStyle}>暂无课次：支付成功托管入账后自动排课生成课时列表。</Text>
            ) : (
              lessons.map((lesson) => (
                <View
                  key={lesson.lessonNo ?? String(lesson.seqNo)}
                  style={{ paddingTop: '16rpx', paddingBottom: '16rpx', borderTop: '1rpx solid #f0f1f3' }}
                >
                  <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center' }}>
                    <Text style={{ ...textStyle, fontWeight: 600, marginRight: '12rpx' }}>第 {lesson.seqNo ?? '-'} 节</Text>
                    <Text style={badgeStyle}>{LESSON_STATUS_LABELS[lesson.status ?? ''] ?? lesson.status ?? '-'}</Text>
                    {lesson.noShowParty && lesson.noShowParty !== 'NONE' ? (
                      <Text style={{ ...badgeStyle, marginLeft: '12rpx', color: '#cb2634' }}>爽约责任：{lesson.noShowParty}</Text>
                    ) : null}
                  </View>
                  <Text style={mutedStyle}>上课时间 {formatDateTime(lesson.scheduledStart)}</Text>
                  {lesson.confirmDeadline ? (
                    <Text style={mutedStyle}>确认截止 {formatDateTime(lesson.confirmDeadline)}（超时未确认转仲裁）</Text>
                  ) : null}
                  <Text style={mutedStyle}>课次编号 {lesson.lessonNo ?? '-'}</Text>
                  <View style={{ marginTop: '8rpx' }}>
                    {lesson.status === 'PENDING_CONFIRM' ? (
                      <Button
                        type='primary'
                        size='mini'
                        disabled={confirmingLessonNo === lesson.lessonNo}
                        onClick={() => void onConfirm(lesson)}
                      >
                        {confirmingLessonNo === lesson.lessonNo ? '确认中…' : '确认消课'}
                      </Button>
                    ) : lesson.status === 'CONFIRMED' || lesson.status === 'SETTLED' ? (
                      <Text style={mutedStyle}>已确认消课（T+1 结算给教师）</Text>
                    ) : null}
                  </View>
                </View>
              ))
            )}
          </View>

          <View style={{ ...cardStyle, border: '1rpx solid #ffd591', backgroundColor: '#fffbe6' }}>
            <Text style={cardTitleStyle}>申请退费</Text>
            <Text style={textStyle}>
              仅未消课部分可退：剩余 {remainingLessons} 课时 × ¥{fenToYuan(detail.unitPrice)} ≈ ¥
              {fenToYuan(remainingLessons * (detail.unitPrice ?? 0))}；已消课部分不退。
            </Text>
            <Text style={mutedStyle}>退款受理后 3 个工作日内原路退回。</Text>

            {refundable ? (
              <View>
                <Text style={{ ...labelStyle, marginTop: '20rpx' }}>退费原因</Text>
                <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
                  {REFUND_REASONS.map((reason) => (
                    <View
                      key={reason.value}
                      style={refundReason === reason.value ? chipActiveStyle : chipStyle}
                      onClick={() => setRefundReason(reason.value)}
                    >
                      <Text>{reason.label}</Text>
                    </View>
                  ))}
                </View>
                <Text style={labelStyle}>补充说明（可选）</Text>
                <Textarea
                  style={textareaStyle}
                  value={refundNote}
                  maxlength={500}
                  placeholder='如：孩子时间冲突，申请退回剩余课时'
                  onInput={(event) => setRefundNote(event.detail.value)}
                />
                {refundError ? (
                  <View style={errorBannerStyle}>
                    <Text>{refundError}</Text>
                  </View>
                ) : null}
                <Button type='primary' size='mini' disabled={refunding} onClick={() => void submitRefund()}>
                  {refunding ? '提交中…' : '申请退费'}
                </Button>
              </View>
            ) : (
              <Text style={{ ...mutedStyle, marginTop: '12rpx' }}>
                {detail.status === 'REFUNDED' ? '订单已退款，未消课课时费已原路退回。' : '当前没有可退的未消课课时。'}
              </Text>
            )}

            {refundResult ? (
              <View style={successBannerStyle}>
                <Text>退款受理成功</Text>
                <Text>退款单号：{refundResult.refundNo ?? '-'}</Text>
                <Text>退款金额：¥{fenToYuan(refundResult.amount)}</Text>
                <Text>
                  预计到账：{refundResult.expectedArrivalDays ?? 3} 个工作日内原路退回（状态 {refundResult.status ?? '-'}）
                </Text>
                <Button type='primary' size='mini' disabled={subscribing} onClick={() => void enableRefundReminder()}>
                  {subscribing ? '设置中…' : '开启退款进展提醒'}
                </Button>
                {subscribeNote ? <Text style={mutedStyle}>{subscribeNote}</Text> : null}
              </View>
            ) : null}
          </View>

          <Button
            size='mini'
            style={{ ...ghostButtonStyle, marginRight: '20rpx' }}
            onClick={() => openPage(buildPageUrl('/pages/parent/lesson-confirm', { orderNo }))}
          >
            去确认消课
          </Button>
          <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/parent/home')}>
            返回首页
          </Button>
        </View>
      ) : null}
    </View>
  )
}
