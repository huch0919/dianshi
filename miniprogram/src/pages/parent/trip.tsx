/**
 * 家长行程进度页（T068 / T071，FR-117、FR-119、US4-AC2）。
 *
 * 数据源 `GET /v1/parent/lessons/{lessonNo}/trip`（TripStatus，与 Web 同源）：
 * - 无有效位置点时显示「教师尚未开始行程」，不展示过期/已清理位置；
 * - 定位授权只影响教师上报，不影响家长查看；查看失败给出重试与返回出口；
 * - 页面提供一键求助入口，课次上下文直接带入。
 */
import { useCallback, useEffect, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import { getParentTrip, type TripStatus } from '../../api/client'
import { buildPageUrl, openPage, readPageParams, requireSession } from '../../core/page'
import SosFab from '../../components/SosFab'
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
  warnBannerStyle,
} from '../../components/ui'

const POINT_LABELS: Record<string, string> = {
  DEPART: '教师已出发',
  ARRIVE: '教师已到达',
  MANUAL: '教师更新了位置',
}

function formatDateTime(value: string | null | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

export default function ParentTripPage() {
  const [params] = useState(() => readPageParams())
  const lessonNo = params.lessonNo ?? ''

  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [trip, setTrip] = useState<TripStatus | null>(null)

  const load = useCallback(async () => {
    setError('')
    try {
      setTrip(await getParentTrip(lessonNo))
    } catch (err) {
      setError(err instanceof Error ? err.message : '行程加载失败，请稍后重试')
    } finally {
      setLoading(false)
    }
  }, [lessonNo])

  useEffect(() => {
    if (!requireSession()) return
    if (!lessonNo) {
      setLoading(false)
      return
    }
    void load()
    // 行程为节点式更新，30 秒轮询足够；页面隐藏后由 Taro 自动暂停定时器回调
    const timer = setInterval(() => {
      void load()
    }, 30_000)
    return () => clearInterval(timer)
  }, [lessonNo, load])

  if (!lessonNo) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>行程进度</Text>
        <EmptyState
          title='缺少课次编号'
          description='请从订单详情或课次页面进入行程进度。'
          actionText='返回首页'
          onAction={() => openPage('/pages/parent/home')}
        />
      </View>
    )
  }

  const lastPoint = trip?.lastPoint ?? null

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>行程进度</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>课次 {lessonNo} · 每 30 秒自动刷新</Text>

      {loading ? (
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载行程…</Text>
        </View>
      ) : null}

      {!loading && error ? (
        <ErrorState title='行程加载失败' description={error} actionText='重试' onAction={load} />
      ) : null}

      {!loading && !error && trip ? (
        <View>
          <View style={cardStyle}>
            <View style={{ display: 'flex', flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
              <Text style={cardTitleStyle}>当前状态</Text>
              <Text style={badgeStyle}>{trip.tripShared ? '共享中' : '未共享'}</Text>
            </View>

            {!trip.tripShared ? (
              <View style={warnBannerStyle}>
                <Text>教师尚未开启行程共享：线下课首访打卡前教师需开启共享，开启后此处会显示出发与到达进度。</Text>
              </View>
            ) : null}

            {lastPoint ? (
              <View style={successBannerStyle}>
                <Text>{POINT_LABELS[lastPoint.pointType ?? ''] ?? '教师已更新位置'}</Text>
                <Text>更新时间：{formatDateTime(lastPoint.recordedAt)}</Text>
                <Text>位置点编号：{lastPoint.pointNo ?? '-'}</Text>
              </View>
            ) : (
              <Text style={mutedStyle}>教师尚未开始行程（暂无有效位置点，已清理的历史位置不会展示）。</Text>
            )}

            <Text style={textStyle}>
              预计到达：{typeof trip.etaMinutes === 'number' ? `${trip.etaMinutes} 分钟` : '暂未提供'}
            </Text>
            <Text style={mutedStyle}>最后更新：{formatDateTime(trip.updatedAt)}</Text>
          </View>

          <View style={cardStyle}>
            <Text style={cardTitleStyle}>安全说明</Text>
            <Text style={mutedStyle}>
              行程为节点式共享（出发/到达/手动更新），不做持续后台轨迹采集；位置数据按平台保留期管理，
              到期后仅保留事件摘要。
            </Text>
          </View>
        </View>
      ) : null}

      <Button
        size='mini'
        style={{ ...ghostButtonStyle, marginRight: '20rpx' }}
        onClick={() => void load()}
      >
        立即刷新
      </Button>
      <Button
        size='mini'
        style={{ ...ghostButtonStyle, marginRight: '20rpx' }}
        onClick={() => openPage(buildPageUrl('/pages/common/sos', { lessonNo }))}
      >
        前往求助页
      </Button>
      <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/parent/home')}>
        返回首页
      </Button>

      <SosFab lessonNo={lessonNo} role='GUARDIAN' bottom={48} />
    </View>
  )
}
