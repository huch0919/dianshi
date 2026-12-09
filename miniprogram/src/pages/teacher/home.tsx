/**
 * 教师工作台（T047 / US2-AC1）：
 * 今日课次 + 待办（待打卡/待完课）+ 审核状态卡片。
 * 未完成入驻时展示与 Web「尚未完成入驻」同语义的引导，且不出现可接单入口；
 * 无课次/加载失败都提供明确出口（查看课次、维护时段、重试、返回）。
 */
import { useCallback, useEffect, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import {
  getTeacherProfile,
  listTeacherLessons,
  type TeacherLesson,
  type TeacherProfile,
  type TeacherVerifyStatus,
} from '../../api/client'
import { ApiError } from '../../core/http'
import { openPage, requireSession } from '../../core/page'
import ErrorState from '../../components/ErrorState'
import SosFab from '../../components/SosFab'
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
  warnBannerStyle,
} from '../../components/ui'

const VERIFY_META: Record<TeacherVerifyStatus, { label: string; hint: string }> = {
  PENDING: { label: '审核中', hint: '资质材料已提交，平台人工核验中；通过后才会出现在家长匹配结果中。' },
  APPROVED: { label: '已认证', hint: '资质核验已通过，可维护可约时段并接受派单。' },
  REJECTED: { label: '未通过', hint: '资质核验未通过，请按驳回原因修正材料后重新提交。' },
  EXPIRED: { label: '资质已过期', hint: '资质已过期，平台已暂停派单，请更新资质材料。' },
}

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

function formatTime(value: string | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${pad(date.getHours())}:${pad(date.getMinutes())}`
}

/** 是否本地时区的今天（教师按本地上课时间感受「今日课次」） */
function isToday(value: string | undefined): boolean {
  if (!value) return false
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return false
  const now = new Date()
  return (
    date.getFullYear() === now.getFullYear() && date.getMonth() === now.getMonth() && date.getDate() === now.getDate()
  )
}

/** 待打卡：已排课/上课中且本课次尚无打卡记录 */
function waitingCheckin(lesson: TeacherLesson): boolean {
  return (lesson.status === 'SCHEDULED' || lesson.status === 'STARTED') && !lesson.teacherCheckinAt
}

/** 待完课：已排课/上课中，且已打卡或已到上课时间（服务端不强制必须先打卡） */
function waitingFinish(lesson: TeacherLesson): boolean {
  if (lesson.status !== 'SCHEDULED' && lesson.status !== 'STARTED') return false
  if (lesson.teacherCheckinAt) return true
  if (!lesson.scheduledStart) return false
  const start = new Date(lesson.scheduledStart)
  return !Number.isNaN(start.getTime()) && start.getTime() <= Date.now()
}

export default function TeacherHomePage() {
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [lessonsError, setLessonsError] = useState('')
  const [profile, setProfile] = useState<TeacherProfile | null>(null)
  const [notOnboarded, setNotOnboarded] = useState(false)
  const [lessons, setLessons] = useState<TeacherLesson[]>([])

  const load = useCallback(async () => {
    setLoading(true)
    setError('')
    setLessonsError('')
    try {
      let teacher: TeacherProfile
      try {
        teacher = await getTeacherProfile({ silent: true })
      } catch (err) {
        if (err instanceof ApiError && (err.status === 404 || err.code === 40400)) {
          setNotOnboarded(true)
          setProfile(null)
          setLessons([])
          return
        }
        throw err
      }
      setNotOnboarded(false)
      setProfile(teacher)
      try {
        setLessons(await listTeacherLessons(undefined, { silent: true }))
      } catch (err) {
        setLessons([])
        setLessonsError(err instanceof Error ? err.message : '课次加载失败，请稍后重试')
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : '工作台加载失败，请稍后重试')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    if (!requireSession()) return
    void load()
  }, [load])

  const todayLessons = lessons
    .filter((lesson) => isToday(lesson.scheduledStart))
    .sort((a, b) => String(a.scheduledStart ?? '').localeCompare(String(b.scheduledStart ?? '')))
  const checkinTodos = todayLessons.filter(waitingCheckin)
  const finishTodos = todayLessons.filter(waitingFinish)
  const verifyStatus = profile?.verifyStatus
  const verifyMeta = verifyStatus ? VERIFY_META[verifyStatus] : null
  const approved = verifyStatus === 'APPROVED'

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>教师工作台</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        查看今日课次与待办，按时打卡、提交完课；完课确认权在家长。
      </Text>

      {loading ? (
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载工作台…</Text>
        </View>
      ) : null}

      {!loading && error ? (
        <ErrorState title='工作台加载失败' description={error} actionText='重试' onAction={load} />
      ) : null}

      {!loading && !error && notOnboarded ? (
        <View>
          <View style={{ ...cardStyle, border: '1rpx solid #ffd591', backgroundColor: '#fffbe6' }}>
            <Text style={cardTitleStyle}>尚未完成入驻</Text>
            <Text style={textStyle}>提交资质材料并通过审核后，才会出现在家长匹配结果中并获得派单。</Text>
            <Text style={mutedStyle}>当前状态：待提交入驻申请</Text>
            <View style={{ marginTop: '20rpx' }}>
              <Button type='primary' size='mini' onClick={() => openPage('/pages/teacher/onboarding')}>
                立即完成入驻
              </Button>
            </View>
          </View>
        </View>
      ) : null}

      {!loading && !error && !notOnboarded ? (
        <View>
          <View style={cardStyle}>
            <View style={{ display: 'flex', flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
              <Text style={cardTitleStyle}>审核状态</Text>
              <Text style={badgeStyle}>{verifyMeta?.label ?? '未知'}</Text>
            </View>
            <Text style={textStyle}>教师：{profile?.displayName ?? '-'}</Text>
            <Text style={mutedStyle}>{verifyMeta?.hint ?? '暂未获取审核状态，可进入入驻页查看。'}</Text>
            {profile?.certExpireAt ? <Text style={mutedStyle}>资质到期日：{profile.certExpireAt}</Text> : null}
            {!approved ? (
              <View style={{ ...warnBannerStyle, marginTop: '16rpx' }}>
                <Text>审核通过前不展示接单入口，也不参与派单。</Text>
              </View>
            ) : null}
            <View style={{ marginTop: '20rpx' }}>
              <Button type='primary' size='mini' style={{ marginRight: '20rpx' }} onClick={() => openPage('/pages/teacher/onboarding')}>
                查看入驻与审核
              </Button>
              {approved ? (
                <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/schedule')}>
                  维护可约时段
                </Button>
              ) : null}
            </View>
          </View>

          {lessonsError ? (
            <View style={{ ...cardStyle, border: '1rpx solid #f5c2c7' }}>
              <Text style={cardTitleStyle}>课次加载失败</Text>
              <Text style={mutedStyle}>{lessonsError}</Text>
              <View style={{ marginTop: '16rpx' }}>
                <Button type='primary' size='mini' onClick={load}>
                  重试
                </Button>
              </View>
            </View>
          ) : null}

          <View style={cardStyle}>
            <Text style={cardTitleStyle}>今日课次（{todayLessons.length}）</Text>
            {!lessonsError && todayLessons.length === 0 ? (
              <View>
                <Text style={mutedStyle}>今天没有排课。可查看全部课次或维护可约时段等待派单。</Text>
                <View style={{ marginTop: '16rpx' }}>
                  <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => openPage('/pages/teacher/lessons')}>
                    查看全部课次
                  </Button>
                  {approved ? (
                    <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/schedule')}>
                      维护可约时段
                    </Button>
                  ) : null}
                </View>
              </View>
            ) : null}
            {todayLessons.map((lesson) => (
              <View
                key={lesson.lessonNo ?? `${lesson.orderNo}-${lesson.scheduledStart}`}
                style={{ paddingTop: '16rpx', paddingBottom: '16rpx', borderTop: '1rpx solid #f0f1f3' }}
              >
                <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center' }}>
                  <Text style={{ ...textStyle, fontWeight: 600, marginRight: '12rpx' }}>
                    {formatTime(lesson.scheduledStart)} - {formatTime(lesson.scheduledEnd)}
                  </Text>
                  <Text style={badgeStyle}>{LESSON_STATUS_LABELS[lesson.status ?? ''] ?? lesson.status ?? '-'}</Text>
                </View>
                <Text style={mutedStyle}>
                  学生 {lesson.studentNickname ?? '-'} · {lesson.mode === 'OFFLINE' ? '线下' : '线上'} · 课次 {lesson.lessonNo ?? '-'}
                </Text>
                {waitingCheckin(lesson) ? (
                  <View style={{ marginTop: '12rpx' }}>
                    <Button
                      type='primary'
                      size='mini'
                      onClick={() => openPage(`/pages/teacher/checkin?lessonNo=${encodeURIComponent(lesson.lessonNo ?? '')}`)}
                    >
                      去打卡
                    </Button>
                  </View>
                ) : null}
                {waitingFinish(lesson) ? (
                  <View style={{ marginTop: '12rpx' }}>
                    <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/lessons')}>
                      去提交完课
                    </Button>
                  </View>
                ) : null}
              </View>
            ))}
          </View>

          <View style={cardStyle}>
            <Text style={cardTitleStyle}>今日待办</Text>
            <Text style={textStyle}>待打卡：{checkinTodos.length} 节</Text>
            <Text style={textStyle}>待完课：{finishTodos.length} 节</Text>
            {checkinTodos.length === 0 && finishTodos.length === 0 ? (
              <Text style={{ ...mutedStyle, marginTop: '8rpx' }}>当前没有待办，记得按时到达并完成履约。</Text>
            ) : (
              <Text style={{ ...mutedStyle, marginTop: '8rpx' }}>
                {checkinTodos.length > 0 ? '请优先完成到课打卡，超范围时以服务端核验结果为准。' : '已打卡的课次请及时提交完课。'}
              </Text>
            )}
            {checkinTodos.length > 0 ? (
              <View style={{ marginTop: '16rpx' }}>
                <Button
                  type='primary'
                  size='mini'
                  onClick={() =>
                    openPage(`/pages/teacher/checkin?lessonNo=${encodeURIComponent(checkinTodos[0]?.lessonNo ?? '')}`)
                  }
                >
                  去最近一节打卡
                </Button>
              </View>
            ) : null}
          </View>

          <View style={{ ...cardStyle, backgroundColor: '#e8f7ec' }}>
            <Text style={cardTitleStyle}>今日收入提示</Text>
            <Text style={mutedStyle}>收入台账由服务端按家长确认消课 T+1 结算生成，移动端只展示后端返回值。</Text>
            <View style={{ marginTop: '12rpx' }}>
              <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/earnings')}>
                查看我的收入
              </Button>
            </View>
          </View>
        </View>
      ) : null}

      {!loading && !error && notOnboarded ? (
        <View style={successBannerStyle}>
          <Text>完成入驻并通过审核后，此处会显示今日课次、待办与接单入口。</Text>
        </View>
      ) : null}

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>常用入口</Text>
        <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx', marginBottom: '16rpx' }} onClick={() => openPage('/pages/teacher/lessons')}>
          我的课次
        </Button>
        <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx', marginBottom: '16rpx' }} onClick={() => openPage('/pages/teacher/earnings')}>
          我的收入
        </Button>
        <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx', marginBottom: '16rpx' }} onClick={() => openPage('/pages/teacher/onboarding')}>
          入驻与审核
        </Button>
        {approved ? (
          <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/schedule')}>
            可约时段
          </Button>
        ) : null}
      </View>

      <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => openPage('/pages/common/account')}>
        我的账号
      </Button>
      <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/common/notifications')}>
        消息中心
      </Button>

      {/* T070：教师端核心页一步求助（课次未知时弹窗补齐） */}
      <SosFab role='TEACHER' bottom={48} />
    </View>
  )
}
