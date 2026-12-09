/**
 * 教师行程共享页（T067 / T071，FR-117、FR-119、US4-AC4）。
 *
 * 只做**节点式**上报：出发（DEPART）、到达（ARRIVE）、手动更新（MANUAL）三个动作，
 * MUST NOT 使用 onLocationChange 或后台定位持续采集。
 * 定位被拒绝/不可用时降级为「纯状态流转」：仍可开启/关闭共享，只是不上报位置点，
 * 并给出改为手动确认到课的出口，绝不阻断履约。
 */
import { useCallback, useRef, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import { recordTripPoint, setTripShare, type TripPointType } from '../../api/client'
import { ApiError } from '../../core/http'
import { getLastLocationFailure, getLocationSafely, requestLocationAuth } from '../../core/location'
import { buildPageUrl, openPage, readPageParams } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import EmptyState from '../../components/EmptyState'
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
  warnBannerStyle,
} from '../../components/ui'

const POINT_LABELS: Record<TripPointType, string> = {
  DEPART: '出发',
  ARRIVE: '到达',
  MANUAL: '更新位置',
}

interface LocalPoint {
  pointType: TripPointType
  recordedAt: string
}

function formatDateTime(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

export default function TeacherTripPage() {
  const [params] = useState(() => readPageParams())
  const lessonNo = params.lessonNo ?? ''

  const [shared, setShared] = useState(false)
  const [points, setPoints] = useState<LocalPoint[]>([])
  const [busy, setBusy] = useState('')
  const [note, setNote] = useState('')
  const [error, setError] = useState('')
  const [locationDenied, setLocationDenied] = useState(false)
  const shareKeysRef = useRef<Record<string, string>>({})

  const keyFor = useCallback((scope: string): string => {
    const cached = shareKeysRef.current[scope]
    if (cached) return cached
    const key = newIdempotencyKey()
    shareKeysRef.current[scope] = key
    return key
  }, [])

  const toggleShare = useCallback(async (next: boolean): Promise<void> => {
    setBusy(next ? 'on' : 'off')
    setError('')
    setNote('')
    try {
      const result = await setTripShare(lessonNo, next, keyFor(`share-${next}`))
      delete shareKeysRef.current[`share-${next}`]
      setShared(result.tripShared)
      setNote(next ? '行程共享已开启，家长可查看到达进度。' : '行程共享已关闭。')
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        delete shareKeysRef.current[`share-${next}`]
      }
      setError(err instanceof Error ? err.message : '行程共享设置失败，请稍后重试')
    } finally {
      setBusy('')
    }
  }, [keyFor, lessonNo])

  /** 上报一个节点；定位不可用时降级为纯状态提示，不抛错、不阻断 */
  const recordPoint = useCallback(async (pointType: TripPointType): Promise<void> => {
    setBusy(pointType)
    setError('')
    setNote('')

    const location = await getLocationSafely(pointType !== 'MANUAL')
    if (!location) {
      setLocationDenied(true)
      const failure = getLastLocationFailure()
      setNote(
        `${failure?.message ?? '定位不可用'}：已降级为纯状态流转，本次不新增位置点；` +
          '可继续开启共享并正常上课，到课请使用「手动确认到课」。'
      )
      setBusy('')
      return
    }

    try {
      // 开始行程前必须先开启共享，否则家长端看不到进度
      if (!shared) {
        const shareResult = await setTripShare(lessonNo, true, keyFor('share-on'))
        delete shareKeysRef.current['share-on']
        setShared(shareResult.tripShared)
      }
      await recordTripPoint(
        lessonNo,
        {
          pointType,
          latitude: location.latitude,
          longitude: location.longitude,
          accuracyM: location.accuracyM,
          recordedAt: location.recordedAt,
        },
        keyFor(`point-${pointType}`)
      )
      delete shareKeysRef.current[`point-${pointType}`]
      setPoints((prev) => [...prev, { pointType, recordedAt: location.recordedAt }])
      setNote(`已上报「${POINT_LABELS[pointType]}」，家长端行程进度已更新。`)
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        delete shareKeysRef.current[`point-${pointType}`]
      }
      setError(err instanceof Error ? err.message : '位置点上报失败，请稍后重试')
    } finally {
      setBusy('')
    }
  }, [keyFor, lessonNo, shared])

  const askAuth = useCallback(async (): Promise<void> => {
    const granted = await requestLocationAuth()
    setLocationDenied(!granted)
    setNote(granted ? '已获得定位授权，可重新上报位置点。' : '仍未授权定位；可继续使用纯状态流转与手动确认到课。')
  }, [])

  if (!lessonNo) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>行程共享</Text>
        <EmptyState
          title='缺少课次编号'
          description='请从今日课次进入行程共享。'
          actionText='返回首页'
          onAction={() => openPage('/pages/teacher/home')}
        />
      </View>
    )
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>行程共享</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        课次 {lessonNo} · 仅在出发/到达/手动更新时采集一次位置，不做持续后台轨迹。
      </Text>

      <View style={cardStyle}>
        <View style={{ display: 'flex', flexDirection: 'row', alignItems: 'center' }}>
          <Text style={{ ...cardTitleStyle, marginBottom: 0, marginRight: '16rpx' }}>共享状态</Text>
          <Text style={badgeStyle}>{shared ? '已开启' : '未开启'}</Text>
        </View>
        <Text style={mutedStyle}>
          首次线下课打卡前必须开启共享；关闭后家长端不再展示新的行程位置，已上报记录按保留期管理。
        </Text>
        <View style={{ marginTop: '20rpx' }}>
          <Button
            type='primary'
            size='mini'
            style={{ marginRight: '20rpx' }}
            disabled={busy !== '' || shared}
            onClick={() => void toggleShare(true)}
          >
            开启共享
          </Button>
          <Button size='mini' style={ghostButtonStyle} disabled={busy !== '' || !shared} onClick={() => void toggleShare(false)}>
            关闭共享
          </Button>
        </View>
      </View>

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>节点上报</Text>
        <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
          <Button
            type='primary'
            size='mini'
            style={{ marginRight: '20rpx', marginBottom: '16rpx' }}
            disabled={busy !== ''}
            onClick={() => void recordPoint('DEPART')}
          >
            {busy === 'DEPART' ? '上报中…' : '开始行程（出发）'}
          </Button>
          <Button
            size='mini'
            style={{ ...ghostButtonStyle, marginRight: '20rpx', marginBottom: '16rpx' }}
            disabled={busy !== ''}
            onClick={() => void recordPoint('ARRIVE')}
          >
            {busy === 'ARRIVE' ? '上报中…' : '已到达'}
          </Button>
          <Button
            size='mini'
            style={{ ...ghostButtonStyle, marginBottom: '16rpx' }}
            disabled={busy !== ''}
            onClick={() => void recordPoint('MANUAL')}
          >
            {busy === 'MANUAL' ? '上报中…' : '手动更新位置'}
          </Button>
        </View>

        {note ? (
          <View style={successBannerStyle}>
            <Text>{note}</Text>
          </View>
        ) : null}
        {error ? (
          <View style={errorBannerStyle}>
            <Text>{error}</Text>
          </View>
        ) : null}

        {locationDenied ? (
          <View style={warnBannerStyle}>
            <Text>定位不可用已降级：不影响上课与结算，可手动确认到课或重新授权定位。</Text>
            <View style={{ marginTop: '12rpx', display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
              <Button size='mini' style={{ marginRight: '20rpx' }} onClick={() => void askAuth()}>
                去授权定位
              </Button>
              <Button
                size='mini'
                style={ghostButtonStyle}
                onClick={() => openPage(buildPageUrl('/pages/teacher/checkin', { lessonNo }))}
              >
                手动确认到课
              </Button>
            </View>
          </View>
        ) : null}

        {points.length > 0 ? (
          <View style={{ marginTop: '8rpx' }}>
            {points.map((point, index) => (
              <Text key={`${point.pointType}-${index}`} style={textStyle}>
                {formatDateTime(point.recordedAt)} · {POINT_LABELS[point.pointType]}
              </Text>
            ))}
          </View>
        ) : (
          <Text style={mutedStyle}>本次进入页面后尚未上报位置点。</Text>
        )}
      </View>

      <Button
        size='mini'
        style={{ ...ghostButtonStyle, marginRight: '20rpx' }}
        onClick={() => openPage(buildPageUrl('/pages/common/sos', { lessonNo }))}
      >
        前往求助页
      </Button>
      <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/home')}>
        返回首页
      </Button>
    </View>
  )
}
