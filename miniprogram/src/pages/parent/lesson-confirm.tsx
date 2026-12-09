/**
 * 家长确认消课页（T037）：选择待确认课次 → confirmLesson（幂等）。
 * 确认成功后提示进入 T+1 结算；无待确认课次时给回订单详情的出口。
 */
import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import { confirmLesson, getOrderDetail, type Lesson, type OrderDetail } from '../../api/client'
import { ApiError } from '../../core/http'
import { buildPageUrl, openPage, readPageParams, requireSession } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import EmptyState from '../../components/EmptyState'
import ErrorState from '../../components/ErrorState'
import {
  badgeStyle,
  cardStyle,
  cardTitleStyle,
  errorBannerStyle,
  ghostButtonStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  successBannerStyle,
  textStyle,
} from '../../components/ui'

function formatDateTime(value: string | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

export default function LessonConfirmPage() {
  const [params] = useState(() => readPageParams())
  const orderNo = params.orderNo ?? ''

  const [loading, setLoading] = useState(true)
  const [pageError, setPageError] = useState('')
  const [detail, setDetail] = useState<OrderDetail | null>(null)
  const [selectedLessonNo, setSelectedLessonNo] = useState('')
  const [confirming, setConfirming] = useState(false)
  const [tip, setTip] = useState('')
  const [actionError, setActionError] = useState('')
  const keysRef = useRef<Record<string, string>>({})

  const load = useCallback(async () => {
    setLoading(true)
    setPageError('')
    try {
      const data = await getOrderDetail(orderNo)
      setDetail(data)
      const pending = (data.lessons ?? []).filter((lesson) => lesson.status === 'PENDING_CONFIRM')
      setSelectedLessonNo((prev) => (prev && pending.some((item) => item.lessonNo === prev) ? prev : pending[0]?.lessonNo ?? ''))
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
        <Text style={pageTitleStyle}>确认消课</Text>
        <EmptyState
          title='缺少订单编号'
          description='请从订单详情页进入确认消课。'
          actionText='返回首页'
          onAction={() => openPage('/pages/parent/home')}
        />
      </View>
    )
  }

  const pendingLessons = (detail?.lessons ?? []).filter((lesson) => lesson.status === 'PENDING_CONFIRM')

  function keyFor(lessonNo: string): string {
    const cached = keysRef.current[lessonNo]
    if (cached) return cached
    const key = newIdempotencyKey()
    keysRef.current[lessonNo] = key
    return key
  }

  async function confirmSelected(): Promise<void> {
    if (!selectedLessonNo) {
      setActionError('请先选择要确认的课次')
      return
    }
    setTip('')
    setActionError('')
    setConfirming(true)
    try {
      await confirmLesson(orderNo, selectedLessonNo, keyFor(selectedLessonNo))
      delete keysRef.current[selectedLessonNo]
      setTip('已确认消课，平台将于 T+1 结算给教师；可在订单详情查看进度。')
      await load()
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        delete keysRef.current[selectedLessonNo]
      }
      setActionError(err instanceof Error ? err.message : '确认失败，请稍后重试')
    } finally {
      setConfirming(false)
    }
  }

  function lessonRow(lesson: Lesson) {
    const checked = selectedLessonNo === lesson.lessonNo
    return (
      <View
        key={lesson.lessonNo ?? String(lesson.seqNo)}
        style={{
          paddingTop: '16rpx',
          paddingBottom: '16rpx',
          borderTop: '1rpx solid #f0f1f3',
        }}
        onClick={() => setSelectedLessonNo(lesson.lessonNo ?? '')}
      >
        <View style={{ display: 'flex', flexDirection: 'row', alignItems: 'center' }}>
          <View
            style={{
              width: '32rpx',
              height: '32rpx',
              marginRight: '16rpx',
              borderRadius: '50%',
              border: '1rpx solid #165dff',
              backgroundColor: checked ? '#165dff' : '#ffffff',
            }}
          />
          <Text style={{ ...textStyle, fontWeight: 600, marginRight: '12rpx' }}>第 {lesson.seqNo ?? '-'} 节</Text>
          <Text style={badgeStyle}>待确认</Text>
        </View>
        <Text style={mutedStyle}>上课时间 {formatDateTime(lesson.scheduledStart)}</Text>
        <Text style={mutedStyle}>确认截止 {formatDateTime(lesson.confirmDeadline)}（超时未确认转仲裁）</Text>
        <Text style={mutedStyle}>课次编号 {lesson.lessonNo ?? '-'}</Text>
      </View>
    )
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>确认消课</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        订单 {orderNo} · 确认后触发平台 T+1 结算给教师，重复确认幂等。
      </Text>

      {loading ? (
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载课次…</Text>
        </View>
      ) : null}

      {!loading && pageError ? (
        <ErrorState title='课次加载失败' description={pageError} actionText='重试' onAction={load} />
      ) : null}

      {!loading && !pageError && detail ? (
        <View>
          {pendingLessons.length === 0 ? (
            <EmptyState
              title='暂无需确认的课次'
              description='只有教师标记完课、进入待确认状态的课次才需要家长确认。'
              actionText='返回订单详情'
              onAction={() => openPage(buildPageUrl('/pages/parent/order-detail', { orderNo }))}
            />
          ) : (
            <View style={cardStyle}>
              <Text style={cardTitleStyle}>选择待确认课次</Text>
              {pendingLessons.map((lesson) => lessonRow(lesson))}

              {tip ? (
                <View style={successBannerStyle}>
                  <Text>{tip}</Text>
                </View>
              ) : null}
              {actionError ? (
                <View style={errorBannerStyle}>
                  <Text>{actionError}</Text>
                </View>
              ) : null}

              <View style={{ marginTop: '24rpx' }}>
                <Button type='primary' size='mini' disabled={confirming} onClick={() => void confirmSelected()}>
                  {confirming ? '确认中…' : '确认消课'}
                </Button>
              </View>
              <Text style={{ ...mutedStyle, marginTop: '12rpx' }}>
                网络失败可重试，不会重复结算；如对消课有异议，请先在订单详情申请退费或联系客服。
              </Text>
            </View>
          )}

          <Button
            size='mini'
            style={{ ...ghostButtonStyle, marginRight: '20rpx' }}
            onClick={() => openPage(buildPageUrl('/pages/parent/order-detail', { orderNo }))}
          >
            返回订单详情
          </Button>
          <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/parent/home')}>
            返回首页
          </Button>
        </View>
      ) : null}
    </View>
  )
}
