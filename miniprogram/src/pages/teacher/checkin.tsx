/**
 * 教师到课打卡页（T051 / FR-112、US2-AC4）。
 *
 * - 从工作台/课次页带 lessonNo 进入；未带编号时列出可打卡课次供选择；
 * - 定位打卡与「手动确认到课」由 CheckinPanel 统一处理：
 *   超范围以服务端 409 为准并明确提示，定位被拒时才开放手动确认并标注无定位来源。
 */
import { useCallback, useEffect, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import { listTeacherLessons, type TeacherLesson } from '../../api/client'
import { buildPageUrl, openPage, readPageParams, requireSession } from '../../core/page'
import CheckinPanel from '../../components/CheckinPanel'
import EmptyState from '../../components/EmptyState'
import ErrorState from '../../components/ErrorState'
import {
  badgeStyle,
  cardStyle,
  ghostButtonStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  textStyle,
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

function formatDateTime(value: string | null | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(
    date.getMinutes()
  )}`
}

/** 需要打卡的课次：已排课/上课中且尚无打卡记录 */
function waitingCheckin(lesson: TeacherLesson): boolean {
  return (lesson.status === 'SCHEDULED' || lesson.status === 'STARTED') && !lesson.teacherCheckinAt
}

export default function TeacherCheckinPage() {
  const [params] = useState(() => readPageParams())
  const lessonNo = params.lessonNo ?? ''

  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [lessons, setLessons] = useState<TeacherLesson[]>([])

  const load = useCallback(async () => {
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

  if (loading) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>到课打卡</Text>
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载课次…</Text>
        </View>
      </View>
    )
  }

  if (error) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>到课打卡</Text>
        <ErrorState title='课次加载失败' description={error} actionText='重试' onAction={load} />
        <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/lessons')}>
          返回我的课次
        </Button>
      </View>
    )
  }

  if (!lessonNo) {
    const candidates = lessons.filter(waitingCheckin)
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>到课打卡</Text>
        <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>请选择要打卡的课次；也可从我的课次页直接进入。</Text>
        {candidates.length === 0 ? (
          <EmptyState
            title='暂无待打卡课次'
            description='已排课且尚未打卡的课次会出现在这里。'
            actionText='查看全部课次'
            onAction={() => openPage('/pages/teacher/lessons')}
          />
        ) : (
          candidates.map((lesson) => (
            <View key={lesson.lessonNo} style={cardStyle}>
              <View style={{ display: 'flex', flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
                <Text style={{ ...textStyle, fontWeight: 600 }}>{lesson.studentNickname ?? '学生'}</Text>
                <Text style={badgeStyle}>{LESSON_STATUS_LABELS[lesson.status ?? ''] ?? lesson.status ?? '-'}</Text>
              </View>
              <Text style={mutedStyle}>上课时间 {formatDateTime(lesson.scheduledStart)}</Text>
              <Text style={mutedStyle}>课次编号 {lesson.lessonNo ?? '-'}</Text>
              <View style={{ marginTop: '16rpx' }}>
                <Button
                  type='primary'
                  size='mini'
                  onClick={() => openPage(buildPageUrl('/pages/teacher/checkin', { lessonNo: lesson.lessonNo ?? '' }))}
                >
                  去打卡
                </Button>
              </View>
            </View>
          ))
        )}
        <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/home')}>
          返回工作台
        </Button>
      </View>
    )
  }

  const lesson = lessons.find((item) => item.lessonNo === lessonNo)

  if (!lesson) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>到课打卡</Text>
        <EmptyState
          title='未找到该课次'
          description={`课次 ${lessonNo} 不在你的课次列表中，请从课次页重新进入。`}
          actionText='返回我的课次'
          onAction={() => openPage('/pages/teacher/lessons')}
        />
      </View>
    )
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>到课打卡</Text>
      <View style={cardStyle}>
        <View style={{ display: 'flex', flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
          <Text style={{ ...textStyle, fontWeight: 600 }}>{lesson.studentNickname ?? '学生'}</Text>
          <Text style={badgeStyle}>{LESSON_STATUS_LABELS[lesson.status ?? ''] ?? lesson.status ?? '-'}</Text>
        </View>
        <Text style={mutedStyle}>上课时间 {formatDateTime(lesson.scheduledStart)} - {formatDateTime(lesson.scheduledEnd)}</Text>
        <Text style={mutedStyle}>授课方式 {lesson.mode === 'OFFLINE' ? '线下' : '线上'} · 课次 {lesson.lessonNo ?? '-'}</Text>
        {lesson.studentMinorFlag ? (
          <Text style={mutedStyle}>未成年人信息已按规则脱敏，仅展示上课必需信息。</Text>
        ) : null}
      </View>

      <CheckinPanel lessonNo={lessonNo} checkedInAt={lesson.teacherCheckinAt} onDone={load} />

      <View style={{ marginTop: '24rpx' }}>
        <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => openPage('/pages/teacher/lessons')}>
          返回我的课次
        </Button>
        <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/home')}>
          返回工作台
        </Button>
      </View>
    </View>
  )
}
