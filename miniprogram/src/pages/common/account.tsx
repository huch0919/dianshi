/**
 * 我的账号页（T026）：展示微信绑定状态、解绑（二次确认）与换绑入口。
 * 每次操作失败都保留重试/返回出口；解绑成功后清本地会话并回登录页。
 */
import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { getBinding, unbind, type WechatBindingView } from '../../api/client'
import { ApiError } from '../../core/http'
import { LOGIN_PAGE, signOut } from '../../core/auth'
import { requireSession, backHome } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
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

const ROLE_LABELS: Record<string, string> = {
  GUARDIAN: '家长',
  TEACHER: '教师',
}

/** 格式化绑定时间；无法解析时原样展示 */
function formatDateTime(value: string | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

/** 404 / 40400 表示当前账号没有 ACTIVE 绑定 */
function isNotFound(err: unknown): boolean {
  return err instanceof ApiError && (err.status === 404 || err.code === 40400)
}

export default function AccountPage() {
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState('')
  const [binding, setBinding] = useState<WechatBindingView | null>(null)
  const [notBound, setNotBound] = useState(false)
  const [unbinding, setUnbinding] = useState(false)
  const [actionError, setActionError] = useState('')
  const [actionTip, setActionTip] = useState('')
  const unbindKeyRef = useRef<string>(newIdempotencyKey())

  const load = useCallback(async () => {
    setLoading(true)
    setLoadError('')
    setActionError('')
    try {
      const view = await getBinding()
      setBinding(view)
      setNotBound(false)
    } catch (err) {
      if (isNotFound(err)) {
        setBinding(null)
        setNotBound(true)
      } else {
        setLoadError(err instanceof Error ? err.message : '绑定状态加载失败，请稍后重试')
      }
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    if (!requireSession()) return
    void load()
  }, [load])

  /** 解绑：二次确认后才调用；成功即清会话回登录页 */
  const handleUnbind = useCallback(async () => {
    const confirm = await Taro.showModal({
      title: '解除微信绑定',
      content: '解绑后将无法用当前微信登录本账号，历史记录仍会保留。是否继续？',
      confirmText: '确认解绑',
      confirmColor: '#cb2634',
    })
    if (!confirm.confirm) return
    setUnbinding(true)
    setActionError('')
    setActionTip('')
    try {
      await unbind(unbindKeyRef.current)
      signOut()
      await Taro.showToast({ title: '已解绑', icon: 'success' })
      Taro.reLaunch({ url: LOGIN_PAGE }).catch(() => undefined)
    } catch (err) {
      // 网络失败复用同一幂等键；业务失败后下次点击使用新键
      if (!(err instanceof ApiError && err.retryable)) {
        unbindKeyRef.current = newIdempotencyKey()
      }
      setActionError(err instanceof Error ? err.message : '解绑失败，请稍后重试')
    } finally {
      setUnbinding(false)
    }
  }, [])

  /** 换绑：先提示需解绑，再清会话去登录页绑定新手机号 */
  const handleRebind = useCallback(async () => {
    const confirm = await Taro.showModal({
      title: '换绑提示',
      content: '换绑需先解绑当前微信绑定，解绑后请用新手机号重新登录并绑定。是否前往登录页？',
      confirmText: '去登录页',
    })
    if (!confirm.confirm) return
    signOut()
    Taro.reLaunch({ url: LOGIN_PAGE }).catch(() => undefined)
  }, [])

  if (loading) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>我的账号</Text>
        <Text style={mutedStyle}>加载中…</Text>
      </View>
    )
  }

  if (loadError) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>我的账号</Text>
        <ErrorState title='绑定状态加载失败' description={loadError} actionText='重试' onAction={load} />
      </View>
    )
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>我的账号</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        微信绑定用于登录与账号安全；一个微信只能绑定一个平台账号。
      </Text>

      {actionError ? (
        <View style={errorBannerStyle}>
          <Text>{actionError}</Text>
        </View>
      ) : null}
      {actionTip ? (
        <View style={successBannerStyle}>
          <Text>{actionTip}</Text>
        </View>
      ) : null}

      {notBound ? (
        <View style={cardStyle}>
          <Text style={cardTitleStyle}>微信绑定</Text>
          <Text style={textStyle}>当前账号未绑定微信。</Text>
          <Text style={{ ...mutedStyle, marginTop: '8rpx' }}>
            绑定后可免密登录并接收开课提醒等关键通知。
          </Text>
          <View style={{ marginTop: '28rpx' }}>
            <Button
              type='primary'
              size='mini'
              onClick={() => {
                setActionTip('请重新登录并授权手机号完成绑定。')
                signOut()
                Taro.reLaunch({ url: LOGIN_PAGE }).catch(() => undefined)
              }}
            >
              去绑定
            </Button>
            <Button size='mini' style={{ ...ghostButtonStyle, marginLeft: '20rpx' }} onClick={load}>
              刷新状态
            </Button>
          </View>
        </View>
      ) : (
        <View style={cardStyle}>
          <Text style={cardTitleStyle}>微信绑定</Text>
          <View style={{ marginBottom: '12rpx' }}>
            <Text style={badgeStyle}>{binding?.status === 'ACTIVE' ? '已绑定' : binding?.status ?? '已绑定'}</Text>
          </View>
          <Text style={textStyle}>绑定手机号：{binding?.maskedPhone ?? '-'}</Text>
          <Text style={textStyle}>账号角色：{ROLE_LABELS[binding?.role ?? ''] ?? binding?.role ?? '-'}</Text>
          <Text style={textStyle}>绑定时间：{formatDateTime(binding?.boundAt)}</Text>
          <Text style={{ ...mutedStyle, marginTop: '8rpx' }}>绑定编号：{binding?.bindingNo ?? '-'}</Text>

          <View style={{ marginTop: '28rpx' }}>
            <Button
              type='warn'
              size='mini'
              disabled={unbinding}
              onClick={handleUnbind}
              style={{ marginRight: '20rpx' }}
            >
              {unbinding ? '解绑中…' : '解除绑定'}
            </Button>
            <Button size='mini' style={ghostButtonStyle} onClick={handleRebind}>
              换绑手机号
            </Button>
          </View>
          <Text style={{ ...mutedStyle, marginTop: '16rpx' }}>
            换绑需先解绑当前绑定，再使用新手机号重新登录。解绑不会删除历史订单与课次记录。
          </Text>
        </View>
      )}

      <Button
        size='mini'
        style={{ ...ghostButtonStyle, marginRight: '20rpx' }}
        onClick={() => Taro.navigateTo({ url: '/pages/common/notifications' }).catch(() => undefined)}
      >
        消息中心
      </Button>
      <Button size='mini' style={ghostButtonStyle} onClick={() => Taro.navigateBack().catch(() => backHome())}>
        返回上一页
      </Button>
    </View>
  )
}
