/**
 * 登录页（T024）：微信身份授权 + 手机号授权绑定 + 深链回跳。
 *
 * 链路：`core/auth.login()` 内部调用 Taro.login() 换 code；
 * - 已绑定：直接按角色进入首页（或回跳深链目标页）；
 * - 未绑定：展示 openType=getPhoneNumber 按钮，取得 e.detail.code 后调用 bindPhone；
 * - 绑定冲突：使用 describeBindConflict 给出三种可执行文案，并提供重试 / 联系客服出口。
 * 页面任何分支都有可操作按钮，MUST NOT 白屏或无出口（SC-107）。
 */
import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import type { ButtonProps, CommonEvent } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { bindPhone, describeBindConflict, gotoRoleHome, LOGIN_PAGE, login, restoreSession } from '../../core/auth'
import type { NeedBindState } from '../../core/auth'
import { newIdempotencyKey } from '../../core/uuid'
import { buildPageUrl, readPageParams } from '../../core/page'
import { cardStyle, errorBannerStyle, mutedStyle, pageStyle, pageTitleStyle, textStyle, warnBannerStyle } from '../../components/ui'

/** 页面阶段：加载中 / 待绑定手机号 / 登录失败 / 已登录正在跳转 */
type Stage = 'loading' | 'need-bind' | 'failed' | 'done'

/** 安全解码深链参数（Taro 路由参数可能已被编码一次） */
function safeDecode(value: string): string {
  try {
    return decodeURIComponent(value)
  } catch {
    return value
  }
}

/** 打开人工客服说明（不依赖未开放的客服组件，给出可执行的反馈路径） */
function contactSupport(): void {
  Taro.showModal({
    title: '联系客服',
    content: '请通过小程序右上角「…」菜单的「反馈与投诉」联系人工客服，并提供本次提示文案与手机号。',
    confirmText: '知道了',
    showCancel: false,
  }).catch(() => undefined)
}

export default function LoginPage() {
  const [stage, setStage] = useState<Stage>('loading')
  const [message, setMessage] = useState('')
  /** 绑定中间态：wx.login() 的 code（未绑定时由 login() 返回） */
  const bindStateRef = useRef<NeedBindState | null>(null)
  /** 绑定幂等键：网络失败重试复用，避免 FR-121 重复开通账号 */
  const bindKeyRef = useRef<string>(newIdempotencyKey())
  /** 深链目标页（登录成功后回跳） */
  const redirectRef = useRef<string>('')

  /** 登录成功后的去向：深链目标页优先，否则按角色首页 */
  const finish = useCallback((role: 'GUARDIAN' | 'TEACHER') => {
    setStage('done')
    const redirect = redirectRef.current
    if (redirect && !redirect.startsWith(LOGIN_PAGE)) {
      Taro.reLaunch({ url: redirect }).catch(() => {
        gotoRoleHome(role).catch(() => undefined)
      })
      return
    }
    gotoRoleHome(role).catch(() => undefined)
  }, [])

  /** 发起一次微信登录（同时刷新绑定中间态与幂等键） */
  const startLogin = useCallback(async () => {
    setStage('loading')
    setMessage('')
    bindStateRef.current = null
    bindKeyRef.current = newIdempotencyKey()
    const outcome = await login()
    if (outcome.kind === 'authorized') {
      finish(outcome.role)
      return
    }
    if (outcome.kind === 'need-bind') {
      bindStateRef.current = outcome.state
      setStage('need-bind')
      return
    }
    setStage('failed')
    setMessage(outcome.message)
  }, [finish])

  useEffect(() => {
    const params = readPageParams()
    if (params.redirect) {
      redirectRef.current = safeDecode(params.redirect)
    }
    const role = restoreSession()
    if (role) {
      finish(role)
      return
    }
    void startLogin()
  }, [finish, startLogin])

  /** 手机号授权回调：未拿到 code 时也给出重试出口 */
  const handleGetPhoneNumber = useCallback(
    async (event: CommonEvent<ButtonProps.onGetPhoneNumberEventDetail>) => {
      const current = bindStateRef.current
      if (!current) {
        setStage('failed')
        setMessage('微信登录态已过期，请重新登录后重试')
        return
      }
      const phoneCode = event.detail?.code
      if (!phoneCode) {
        setStage('failed')
        setMessage('未获得手机号授权，可重试；若多次失败请联系客服')
        return
      }
      setStage('loading')
      const outcome = await bindPhone(current.code, phoneCode, bindKeyRef.current)
      if (outcome.kind === 'bound') {
        finish(outcome.role)
        return
      }
      setStage('failed')
      // 三种冲突文案由 core/auth.describeBindConflict 统一给出；失败也保留重试入口
      setMessage(
        outcome.kind === 'conflict'
          ? outcome.reason
            ? describeBindConflict(outcome.reason)
            : outcome.message
          : outcome.message
      )
    },
    [finish]
  )

  /** 重试：重新走一轮微信登录，拿到新的 code 与幂等键 */
  const retry = useCallback(() => {
    void startLogin()
  }, [startLogin])

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>点师</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        家教匹配与履约平台。登录后按账号角色进入家长端或教师端。
      </Text>

      <View style={cardStyle}>
        {stage === 'loading' ? <Text style={textStyle}>正在登录…</Text> : null}

        {stage === 'need-bind' ? (
          <View>
            <Text style={{ ...textStyle, fontWeight: 600 }}>首次登录需绑定手机号</Text>
            <Text style={mutedStyle}>
              授权手机号用于建立家长账号并保障账号安全。平台仅在服务端保存脱敏信息，不在小程序端留存明文。
            </Text>
            <View style={{ marginTop: '28rpx' }}>
              <Button type='primary' openType='getPhoneNumber' onGetPhoneNumber={handleGetPhoneNumber}>
                授权手机号并登录
              </Button>
            </View>
          </View>
        ) : null}

        {stage === 'failed' ? (
          <View>
            <Text style={{ ...textStyle, fontWeight: 600 }}>登录未完成</Text>
            <View style={errorBannerStyle}>
              <Text>{message || '登录失败，请重试'}</Text>
            </View>
            <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
              <Button type='primary' size='mini' onClick={retry} style={{ marginRight: '20rpx' }}>
                重新登录
              </Button>
              <Button size='mini' onClick={contactSupport}>
                联系客服
              </Button>
            </View>
            <Text style={{ ...mutedStyle, marginTop: '20rpx' }}>
              提示：教师账号需先在教师端完成入驻；家长账号在首次授权手机号时自动开通。
            </Text>
          </View>
        ) : null}

        {stage === 'done' ? <Text style={textStyle}>登录成功，正在进入…</Text> : null}
      </View>

      {stage === 'need-bind' ? (
        <View style={warnBannerStyle}>
          <Text>若手机号已被教师账号占用，需使用教师身份登录或联系客服处理。</Text>
        </View>
      ) : null}

      <View style={{ marginTop: '24rpx' }}>
        <Text
          style={{ ...mutedStyle, color: '#165dff' }}
          onClick={() => Taro.reLaunch({ url: buildPageUrl('/pages/common/role-entry', {}) }).catch(() => undefined)}
        >
          返回入口页
        </Text>
      </View>
    </View>
  )
}
