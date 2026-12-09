/**
 * 试课预约页（T034）：调用 bookTrial；时段冲突与「同一师生仅一次优惠」由服务端 409 判定，
 * 前端不做任何自行放宽。预约成功后引导一次性订阅「开课提醒」。
 */
import { useState } from 'react'
import { Button, Picker, Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { bookTrial, type LessonMode, type SubscribeEventType, type Trial } from '../../api/client'
import { ApiError } from '../../core/http'
import { SUBSCRIBE_EVENT_LABELS } from '../../core/templates'
import { requestSubscribe } from '../../core/subscribe'
import { buildPageUrl, openPage, readPageParams } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import EmptyState from '../../components/EmptyState'
import {
  cardStyle,
  cardTitleStyle,
  chipActiveStyle,
  chipStyle,
  errorBannerStyle,
  fieldStyle,
  ghostButtonStyle,
  inputStyle,
  labelStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  successBannerStyle,
  textStyle,
  warnBannerStyle,
} from '../../components/ui'

const TRIAL_STATUS_LABELS: Record<string, string> = {
  BOOKED: '已预约',
  STARTED: '已开始',
  COMPLETED: '已完成',
  CANCELED: '已取消',
  NO_SHOW_TEACHER: '教师爽约',
  NO_SHOW_GUARDIAN: '家长爽约',
  REFUNDED: '已退款',
}

const MODE_OPTIONS: { value: LessonMode; label: string }[] = [
  { value: 'ONLINE', label: '线上' },
  { value: 'OFFLINE', label: '线下' },
]

function pad(value: number): string {
  return String(value).padStart(2, '0')
}

/** 今天的 YYYY-MM-DD */
function today(): string {
  const date = new Date()
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

function fenToYuan(fen: number): string {
  return (fen / 100).toFixed(2)
}

function timeLabel(value: string | undefined): string {
  return typeof value === 'string' && value ? value.replace('T', ' ') : '-'
}

export default function TrialBookingPage() {
  const [params] = useState(() => readPageParams())
  const demandNo = params.demandNo ?? ''
  const teacherNo = params.teacherNo ?? ''
  const matchNo = params.matchNo ?? ''
  const unitPriceFen = Number.parseInt(params.unitPrice ?? '', 10)

  const [startDate, setStartDate] = useState(today())
  const [startTime, setStartTime] = useState('18:00')
  const [endDate, setEndDate] = useState(today())
  const [endTime, setEndTime] = useState('20:00')
  const [mode, setMode] = useState<LessonMode>('ONLINE')

  const [booking, setBooking] = useState(false)
  const [error, setError] = useState('')
  const [conflict, setConflict] = useState('')
  const [trial, setTrial] = useState<Trial | null>(null)
  const [idemKey, setIdemKey] = useState(() => newIdempotencyKey())

  const [subscribing, setSubscribing] = useState(false)
  const [subscribeNote, setSubscribeNote] = useState('')
  const [subscribeKey, setSubscribeKey] = useState(() => newIdempotencyKey())

  if (!demandNo || !teacherNo) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>预约试课</Text>
        <EmptyState
          title='缺少档案或教师信息'
          description='请先从匹配结果页选择一位教师，再进入试课预约。'
          actionText='去匹配'
          onAction={() => openPage('/pages/parent/matching')}
        />
      </View>
    )
  }

  const estimatedPrice = Number.isFinite(unitPriceFen) && unitPriceFen > 0 ? Math.round(unitPriceFen * 0.5) : 0

  async function submitBooking(): Promise<void> {
    setError('')
    setConflict('')
    const startAt = `${startDate}T${startTime}:00`
    const endAt = `${endDate}T${endTime}:00`
    if (!startDate || !startTime || !endDate || !endTime) {
      setError('请选择完整的开始与结束时间')
      return
    }
    if (endAt <= startAt) {
      setError('结束时间需晚于开始时间')
      return
    }
    setBooking(true)
    try {
      const result = await bookTrial(
        {
          demandNo,
          teacherNo,
          matchNo: matchNo || undefined,
          startAt,
          endAt,
          mode,
        },
        idemKey
      )
      setTrial(result)
      Taro.showToast({ title: '试课已预约', icon: 'success' }).catch(() => undefined)
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        setIdemKey(newIdempotencyKey())
      }
      if (err instanceof ApiError && err.status === 409) {
        // 409 由服务端判定：时段冲突或同一师生试课优惠已使用；前端不自行放宽
        setConflict(err.message)
      } else {
        setError(err instanceof Error ? err.message : '预约失败，请稍后重试')
      }
    } finally {
      setBooking(false)
    }
  }

  /** 预约成功后引导订阅：统一走 core/subscribe，模板缺失/拒绝都只提示、不阻断任何功能（FR-115） */
  async function enableReminder(eventType: SubscribeEventType): Promise<void> {
    const trialNo = trial?.trialNo
    if (!trialNo) return
    setSubscribeNote('')
    setSubscribing(true)
    try {
      const outcome = await requestSubscribe(eventType, trialNo, subscribeKey)
      if (outcome.granted) {
        setSubscribeKey(newIdempotencyKey())
        setSubscribeNote(`已开启${SUBSCRIBE_EVENT_LABELS[eventType]}。`)
      } else if (outcome.message) {
        setSubscribeNote(outcome.message)
      } else {
        setSubscribeNote('未开启提醒，不影响试课预约；可稍后在消息中心重试。')
      }
    } finally {
      setSubscribing(false)
    }
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>预约试课</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        需求 {demandNo} · 教师 {teacherNo}
        {matchNo ? ` · 匹配单 ${matchNo}` : ''}
      </Text>

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>明码价格</Text>
        <Text style={textStyle}>
          教师单价 {estimatedPrice > 0 ? `¥${fenToYuan(unitPriceFen)}/课时` : '以匹配结果为准'}
        </Text>
        {estimatedPrice > 0 ? (
          <Text style={textStyle}>
            试课价约 <Text style={{ color: '#165dff', fontWeight: 600 }}>¥{fenToYuan(estimatedPrice)}</Text>
            （首课 5 折，实际以服务端返回为准）
          </Text>
        ) : null}
        <Text style={mutedStyle}>试课不满意可按规则申请首课全额退款，3 个工作日内原路退回。</Text>
      </View>

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>选择试课时段</Text>

        <View style={fieldStyle}>
          <Text style={labelStyle}>开始时间</Text>
          <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
            <Picker
              mode='date'
              value={startDate}
              onChange={(event) => setStartDate(String(event.detail.value))}
            >
              <View style={{ ...inputStyle, width: 'auto', marginRight: '16rpx' }}>
                <Text>{startDate}</Text>
              </View>
            </Picker>
            <Picker
              mode='time'
              value={startTime}
              onChange={(event) => setStartTime(String(event.detail.value))}
            >
              <View style={{ ...inputStyle, width: 'auto' }}>
                <Text>{startTime}</Text>
              </View>
            </Picker>
          </View>
        </View>

        <View style={fieldStyle}>
          <Text style={labelStyle}>结束时间</Text>
          <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
            <Picker mode='date' value={endDate} onChange={(event) => setEndDate(String(event.detail.value))}>
              <View style={{ ...inputStyle, width: 'auto', marginRight: '16rpx' }}>
                <Text>{endDate}</Text>
              </View>
            </Picker>
            <Picker mode='time' value={endTime} onChange={(event) => setEndTime(String(event.detail.value))}>
              <View style={{ ...inputStyle, width: 'auto' }}>
                <Text>{endTime}</Text>
              </View>
            </Picker>
          </View>
        </View>

        <View style={fieldStyle}>
          <Text style={labelStyle}>授课模式</Text>
          <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
            {MODE_OPTIONS.map((option) => (
              <View
                key={option.value}
                style={mode === option.value ? chipActiveStyle : chipStyle}
                onClick={() => setMode(option.value)}
              >
                <Text>{option.label}</Text>
              </View>
            ))}
          </View>
        </View>

        {conflict ? (
          <View style={errorBannerStyle}>
            <Text>{conflict}（时段冲突或试课优惠已使用，请更换时段或教师）</Text>
          </View>
        ) : null}
        {error ? (
          <View style={errorBannerStyle}>
            <Text>{error}</Text>
          </View>
        ) : null}

        <Button type='primary' disabled={booking} onClick={() => void submitBooking()}>
          {booking ? '预约中…' : '预约试课'}
        </Button>
        <Text style={{ ...mutedStyle, marginTop: '16rpx' }}>
          网络失败可重试，不会重复预约（幂等键由客户端携带）；时段冲突与优惠资格以服务端判定为准。
        </Text>
      </View>

      {trial ? (
        <View style={cardStyle}>
          <Text style={cardTitleStyle}>试课已预约</Text>
          <View style={successBannerStyle}>
            <Text>预约成功，请按约定时间上课。</Text>
          </View>
          <Text style={textStyle}>试课编号：{trial.trialNo ?? '-'}</Text>
          <Text style={textStyle}>状态：{TRIAL_STATUS_LABELS[trial.status ?? ''] ?? trial.status ?? '-'}</Text>
          <Text style={textStyle}>试课价：{typeof trial.price === 'number' ? `¥${fenToYuan(trial.price)}` : '-'}</Text>
          <Text style={textStyle}>
            时间：{timeLabel(trial.startAt)} 至 {timeLabel(trial.endAt)}
          </Text>

          <View style={{ marginTop: '24rpx' }}>
            <Button
              type='primary'
              size='mini'
              disabled={subscribing}
              style={{ marginRight: '20rpx' }}
              onClick={() => void enableReminder('LESSON_REMINDER')}
            >
              {subscribing ? '设置中…' : '开启开课提醒'}
            </Button>
            <Button
              size='mini'
              style={ghostButtonStyle}
              disabled={subscribing}
              onClick={() => void enableReminder('CONFIRM_LESSON_NUDGE')}
            >
              开启确认消课提醒
            </Button>
          </View>
          {subscribeNote ? (
            <View style={warnBannerStyle}>
              <Text>{subscribeNote}</Text>
            </View>
          ) : null}

          <View style={{ marginTop: '20rpx' }}>
            <Button
              size='mini'
              style={{ ...ghostButtonStyle, marginRight: '20rpx' }}
              onClick={() =>
                openPage(buildPageUrl('/pages/parent/review', { trialNo: trial.trialNo ?? '' }))
              }
            >
              去评价
            </Button>
            <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/parent/home')}>
              返回首页
            </Button>
          </View>
        </View>
      ) : null}
    </View>
  )
}
