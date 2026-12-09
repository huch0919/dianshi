/**
 * 教师我的课次（T052 / US2-AC5）。
 *
 * 完课提交 `POST /v1/teacher/lessons/{lessonNo}/finish`（202）后进入「待家长确认」，
 * 确认消课与结算的确认权在家长；本页不做任何消课/结算计算，只展示服务端返回状态。
 */
import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { finishTeacherLesson, listTeacherLessons, type TeacherLesson } from '../../api/client'
import { ApiError } from '../../core/http'
import { buildPageUrl, openPage, requireSession } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import EmptyState from '../../components/EmptyState'
import ErrorState from '../../components/ErrorState'
import {
  badgeStyle,
  cardStyle,
  errorBannerStyle,
  ghostButtonStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  successBannerStyle,
  textStyle,
  warnBannerStyle,
} from '../../components/ui'

const LESSON_STATUS_LABELS: Record<string, string> = {
  SCHEDULED: '已排课',
  STARTED: '上课中',
  FINISHED: '已完课',
  PENDING_CONFIRM: '待家长确认',
  CONFIRMED: '已确认',
  PENDING_ARBITRATION: '待仲裁',
  SETTLED: '已结算',
  CANCELED: '已取消',
}

const NO_SHOW_LABELS: Record<string, string> = {
  GUARDIAN: '家长爽约',
  TEACHER: '教师爽约',
  PLATFORM: '平台责任',
}

function formatDateTime(value: string | null | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(
    date.getMinutes()
  )}`
}

/** 可提交完课：已排课/上课中（服务端只接受这两个状态） */
function canFinish(lesson: TeacherLesson): boolean {
  return lesson.status === 'SCHEDULED' || lesson.status === 'STARTED'
}

export default function TeacherLessonsPage() {
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [lessons, setLessons] = useState<TeacherLesson[]>([])
  const [finishingNo, setFinishingNo] = useState('')
  const [tip, setTip] = useState('')
  const [actionError, setActionError] = useState('')
  const finishKeysRef = useRef<Record<string, string>>({})

  const load = useCallback(async () => {
    setLoading(true)
    setError('')
    try {
      setLessons(await listTeacherLessons(undefined, { silent: true }))
    } catch (err) {
      setError(err instanceof Error ? err.message : '课次加载失败，请稍后重试')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    if (!requireSession()) return
    void load()
  }, [load])

  /** 同一课次重试复用同一幂等键，避免重复推进状态 */
  function keyForLesson(lessonNo: string): string {
    const cached = finishKeysRef.current[lessonNo]
    if (cached) return cached
    const key = newIdempotencyKey()
    finishKeysRef.current[lessonNo] = key
    return key
  }

  async function onFinish(lesson: TeacherLesson): Promise<void> {
    const lessonNo = lesson.lessonNo
    if (!lessonNo) return
    setTip('')
    setActionError('')
    const confirm = await Taro.showModal({
      title: '提交完课',
      content: '提交后课次进入「待家长确认」，确认消课与 T+1 结算由家长完成。请确认已按约完成本次授课。',
      confirmText: '提交完课',
    }).catch(() => ({ confirm: false, cancel: true }))
    if (!confirm.confirm) return

    setFinishingNo(lessonNo)
    try {
      await finishTeacherLesson(lessonNo, keyForLesson(lessonNo))
      delete finishKeysRef.current[lessonNo]
      setTip(`课次 ${lessonNo} 已提交完课，等待家长确认消课。`)
      await load()
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        delete finishKeysRef.current[lessonNo]
      }
      setActionError(err instanceof Error ? err.message : '提交完课失败，请稍后重试')
    } finally {
      setFinishingNo('')
    }
  }

  if (loading) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>我的课次</Text>
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载课次…</Text>
        </View>
      </View>
    )
  }

  if (error) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>我的课次</Text>
        <ErrorState title='课次加载失败' description={error} actionText='重试' onAction={load} />
        <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/home')}>
          返回工作台
        </Button>
      </View>
    )
  }

  if (lessons.length === 0) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>我的课次</Text>
        <EmptyState
          title='暂无课次'
          description='家长下单并完成排课后，课次会出现在这里；可先维护可约时段等待派单。'
          actionText='返回工作台'
          onAction={() => openPage('/pages/teacher/home')}
        />
        <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/schedule')}>
          维护可约时段
        </Button>
      </View>
    )
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>我的课次</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        共 {lessons.length} 节；完课后需家长确认，确认后才进入结算。
      </Text>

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

      {lessons.map((lesson) => (
        <View key={lesson.lessonNo ?? `${lesson.orderNo}-${lesson.scheduledStart}`} style={cardStyle}>
          <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between' }}>
            <Text style={{ ...textStyle, fontWeight: 600 }}>学生 {lesson.studentNickname ?? '-'}</Text>
            <Text style={badgeStyle}>{LESSON_STATUS_LABELS[lesson.status ?? ''] ?? lesson.status ?? '-'}</Text>
          </View>
          <Text style={textStyle}>
            {formatDateTime(lesson.scheduledStart)} - {formatDateTime(lesson.scheduledEnd)} · {lesson.mode === 'OFFLINE' ? '线下' : '线上'}
          </Text>
          <Text style={mutedStyle}>课次编号 {lesson.lessonNo ?? '-'} · 订单 {lesson.orderNo ?? '-'}</Text>
          <Text style={mutedStyle}>打卡时间 {formatDateTime(lesson.teacherCheckinAt)}</Text>
          {lesson.confirmDeadline ? (
            <Text style={mutedStyle}>家长确认截止 {formatDateTime(lesson.confirmDeadline)}（超时转仲裁）</Text>
          ) : null}
          {lesson.studentMinorFlag ? <Text style={mutedStyle}>未成年人信息已脱敏，仅展示上课必需信息。</Text> : null}
          {lesson.noShowParty && lesson.noShowParty !== 'NONE' ? (
            <View style={{ ...warnBannerStyle, marginTop: '12rpx' }}>
              <Text>爽约责任：{NO_SHOW_LABELS[lesson.noShowParty] ?? lesson.noShowParty}</Text>
            </View>
          ) : null}

          <View style={{ marginTop: '16rpx' }}>
            {canFinish(lesson) ? (
              <Button
                type='primary'
                size='mini'
                style={{ marginRight: '20rpx' }}
                disabled={finishingNo === lesson.lessonNo}
                onClick={() => void onFinish(lesson)}
              >
                {finishingNo === lesson.lessonNo ? '提交中…' : '提交完课'}
              </Button>
            ) : null}
            {canFinish(lesson) && !lesson.teacherCheckinAt ? (
              <Button
                size='mini'
                style={{ ...ghostButtonStyle, marginRight: '20rpx' }}
                onClick={() => openPage(buildPageUrl('/pages/teacher/checkin', { lessonNo: lesson.lessonNo ?? '' }))}
              >
                去打卡
              </Button>
            ) : null}
            {lesson.status === 'PENDING_CONFIRM' ? (
              <Text style={mutedStyle}>已提交完课，等待家长确认消课（确认权在家长）。</Text>
            ) : null}
          </View>
        </View>
      ))}

      <View style={{ marginTop: '12rpx' }}>
        <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => openPage('/pages/teacher/earnings')}>
          查看我的收入
        </Button>
        <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => void load()}>
          刷新
        </Button>
        <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/home')}>
          返回工作台
        </Button>
      </View>
    </View>
  )
}
