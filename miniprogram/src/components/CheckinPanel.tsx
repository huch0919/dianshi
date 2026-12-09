/**
 * 到课打卡面板（T051 / FR-112、US2-AC4）：定位打卡 + 定位不可用时的手动确认降级。
 *
 * 红线：
 * 1) 距离超范围由服务端 409 返回，面板只如实提示被拒原因（含距离与半径），MUST NOT 静默通过；
 * 2) 手动确认只在定位失败/被拒后开放，调用 `checkin-manual` 并显式标注「无定位来源」，
 *    不伪造成有定位打卡，也不绕过服务端对本人课次的归属校验；
 * 3) 写操作幂等键在面板内持有，网络失败重试复用同一个键。
 */
import { useRef, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { checkinLesson, manualCheckin, type CheckinResult, type ManualCheckinResult } from '../api/client'
import { ApiError } from '../core/http'
import {
  getLastLocationFailure,
  getLocationSafely,
  requestLocationAuth,
  type LocationFailureInfo,
} from '../core/location'
import { newIdempotencyKey } from '../core/uuid'
import {
  cardStyle,
  cardTitleStyle,
  errorBannerStyle,
  ghostButtonStyle,
  mutedStyle,
  successBannerStyle,
  warnBannerStyle,
} from './ui'

export interface CheckinPanelProps {
  lessonNo: string
  /** 已打卡时间（来自课次列表）；非空时提示无需重复打卡 */
  checkedInAt?: string | null
  /** 打卡或手动确认成功后通知页面刷新课次 */
  onDone?: () => void
}

/** 提示条内容：三种语义分别对应成功/降级/被拒 */
interface PanelTip {
  tone: 'success' | 'warn' | 'error'
  text: string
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

export default function CheckinPanel({ lessonNo, checkedInAt, onDone }: CheckinPanelProps) {
  const [locating, setLocating] = useState(false)
  const [manualBusy, setManualBusy] = useState(false)
  const [tip, setTip] = useState<PanelTip | null>(null)
  const [locationFailure, setLocationFailure] = useState<LocationFailureInfo | null>(null)
  const [result, setResult] = useState<CheckinResult | null>(null)
  const [manualResult, setManualResult] = useState<ManualCheckinResult | null>(null)
  // 定位打卡与手动确认各自持有幂等键：同一动作重试复用，避免重复写 safety_event
  const checkinKeyRef = useRef(newIdempotencyKey())
  const manualKeyRef = useRef(newIdempotencyKey())

  const busy = locating || manualBusy

  async function onLocate(): Promise<void> {
    if (busy) return
    setTip(null)
    setManualResult(null)
    setLocating(true)
    try {
      const location = await getLocationSafely(true)
      if (!location) {
        const failure = getLastLocationFailure()
        setLocationFailure(failure)
        setTip({
          tone: 'warn',
          text: `未取得定位：${failure?.message ?? '定位不可用'}。可选择下方的「手动确认到课」，该记录会显式标记为无定位来源。`,
        })
        return
      }
      setLocationFailure(null)
      try {
        const checkinResult = await checkinLesson(
          lessonNo,
          { latitude: location.latitude, longitude: location.longitude },
          checkinKeyRef.current
        )
        checkinKeyRef.current = newIdempotencyKey()
        setResult(checkinResult)
        setTip({
          tone: 'success',
          text: `打卡成功：距授课点 ${checkinResult.distanceMeters ?? '-'} 米，已在授课半径内。`,
        })
        onDone?.()
      } catch (err) {
        // 网络失败可复用幂等键重试；业务被拒（409 超范围/首访未共享）换新键，避免重放同一结果
        if (!(err instanceof ApiError && err.retryable)) {
          checkinKeyRef.current = newIdempotencyKey()
        }
        if (err instanceof ApiError && err.status === 409) {
          setTip({ tone: 'error', text: `打卡被拒：${err.message}。请到授课地点附近后重试定位打卡。` })
        } else {
          setTip({ tone: 'error', text: err instanceof Error ? err.message : '打卡失败，请稍后重试' })
        }
      }
    } finally {
      setLocating(false)
    }
  }

  async function onRequestAuth(): Promise<void> {
    const granted = await requestLocationAuth()
    if (granted) {
      setTip({ tone: 'warn', text: '已开启位置权限，请点击「重新定位打卡」。' })
    } else {
      setTip({ tone: 'warn', text: '仍未开启位置权限，可改用手动确认到课（记录将标记为无定位来源）。' })
    }
  }

  async function onManual(): Promise<void> {
    if (busy) return
    const confirm = await Taro.showModal({
      title: '手动确认到课',
      content: '本次将记录为「手动确认到课（无定位来源）」，不会伪造定位，也不影响后续平台核验。是否确认？',
      confirmText: '确认到课',
    }).catch(() => ({ confirm: false, cancel: true }))
    if (!confirm.confirm) return

    setTip(null)
    setResult(null)
    setManualBusy(true)
    try {
      const manual = await manualCheckin(lessonNo, manualKeyRef.current)
      manualKeyRef.current = newIdempotencyKey()
      setManualResult(manual)
      setTip({ tone: 'warn', text: '已手动确认到课：本次记录显式标记为无定位来源。' })
      onDone?.()
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        manualKeyRef.current = newIdempotencyKey()
      }
      setTip({ tone: 'error', text: err instanceof Error ? err.message : '手动确认失败，请稍后重试' })
    } finally {
      setManualBusy(false)
    }
  }

  return (
    <View style={cardStyle}>
      <Text style={cardTitleStyle}>到课打卡</Text>
      <Text style={mutedStyle}>
        打卡会记录本轮课次的到课时间与位置，并与教师授课基准点比对距离；位置仅用于本次核验，不做持续采集。
      </Text>

      {checkedInAt ? <Text style={{ ...successBannerStyle, marginTop: '16rpx' }}>已打卡：{formatDateTime(checkedInAt)}</Text> : null}

      {tip ? (
        <View
          style={
            tip.tone === 'success'
              ? { ...successBannerStyle, marginTop: '16rpx' }
              : tip.tone === 'warn'
                ? { ...warnBannerStyle, marginTop: '16rpx' }
                : { ...errorBannerStyle, marginTop: '16rpx' }
          }
        >
          <Text>{tip.text}</Text>
        </View>
      ) : null}

      {result ? (
        <View style={{ ...successBannerStyle, marginTop: '12rpx' }}>
          <Text>打卡时间：{formatDateTime(result.checkinAt)}</Text>
          <Text>距授课点：{result.distanceMeters ?? '-'} 米</Text>
        </View>
      ) : null}

      {manualResult ? (
        <View style={{ ...warnBannerStyle, marginTop: '12rpx' }}>
          <Text>确认时间：{formatDateTime(manualResult.checkedInAt)}</Text>
          <Text>来源：手动确认（无定位来源）</Text>
          <Text>核验状态：{manualResult.located === false ? '未采集定位' : '-'}</Text>
          {manualResult.checkinNo ? <Text>记录编号：{manualResult.checkinNo}</Text> : null}
        </View>
      ) : null}

      <View style={{ marginTop: '24rpx' }}>
        <Button type='primary' size='mini' style={{ marginRight: '20rpx' }} disabled={busy} onClick={() => void onLocate()}>
          {locating ? '定位中…' : result || checkedInAt ? '重新定位打卡' : '定位打卡'}
        </Button>
        {locationFailure?.failure === 'DENIED' ? (
          <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} disabled={busy} onClick={() => void onRequestAuth()}>
            去开启定位权限
          </Button>
        ) : null}
        {locationFailure && !result && !checkedInAt && !manualResult ? (
          <Button size='mini' style={ghostButtonStyle} disabled={busy} onClick={() => void onManual()}>
            {manualBusy ? '提交中…' : '手动确认到课'}
          </Button>
        ) : null}
      </View>

      {locationFailure && !result && !checkedInAt && !manualResult ? (
        <Text style={{ ...mutedStyle, marginTop: '12rpx' }}>
          手动确认仅用于定位不可用的场景，会如实标记无定位来源；距离超范围时请到授课地点后重新定位打卡。
        </Text>
      ) : null}
    </View>
  )
}
