/**
 * 微信支付页（T043，R1 合入闸门）：仅在构建期 WECHAT_PAY_ENABLED=true 时可用。
 *
 * 参数来自 POST /v1/orders/{orderNo}/wechat-pay-params（托管方代收下单），
 * 用 Taro.requestPayment 拉起微信支付。约定：
 * - 关闭态：按钮置灰，MUST NOT 调用 wechat-pay-params；
 * - 支付成功/取消/回写延迟都不在前端造新状态，只轮询订单详情，等托管方 DEPOSIT 回调推进；
 * - 服务端 503（闸门关闭或托管方未配置）如实提示回退路径。
 */
import { useEffect, useRef, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { getOrderDetail, getWechatPayParams } from '../../api/client'
import { ApiError } from '../../core/http'
import { WECHAT_PAY_ENABLED } from '../../core/config'
import { buildPageUrl, openPage, readPageParams, requireSession } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import EmptyState from '../../components/EmptyState'
import {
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

/** 轮询订单状态间隔与次数（约 30 秒内确认托管入账） */
const POLL_INTERVAL_MS = 2000
const POLL_MAX_TIMES = 15

/**
 * 已支付状态：PAID 为回调推进的中间态，IN_ESCROW 为最终托管态；
 * 前端只读展示，不写状态（spec：不引入新中间态）。
 */
const PAID_STATUSES = ['PAID', 'IN_ESCROW', 'PARTIALLY_CONSUMED', 'COMPLETED']

export default function PayPage() {
  const [params] = useState(() => readPageParams())
  const orderNo = params.orderNo ?? ''

  const [paying, setPaying] = useState(false)
  const [paid, setPaid] = useState(false)
  const [message, setMessage] = useState('')
  const [error, setError] = useState('')
  const idemKeyRef = useRef(newIdempotencyKey())
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null)

  useEffect(() => {
    requireSession()
    return () => {
      if (timerRef.current) clearTimeout(timerRef.current)
    }
  }, [])

  if (!orderNo) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>微信支付</Text>
        <EmptyState
          title='缺少订单编号'
          description='请从订单详情页发起支付。'
          actionText='返回首页'
          onAction={() => openPage('/pages/parent/home')}
        />
      </View>
    )
  }

  /** 轮询订单详情，直到托管回调推进到已支付/托管态；超时如实提示「处理中」，不伪造状态 */
  async function pollPaid(remaining: number): Promise<void> {
    try {
      const detail = await getOrderDetail(orderNo)
      if (detail.status && PAID_STATUSES.includes(detail.status)) {
        setPaid(true)
        setMessage('支付成功，课时费已进入第三方托管。')
        return
      }
    } catch {
      // 单次查询失败不打断轮询（托管回调可能晚于支付完成）
    }
    if (remaining <= 1) {
      setMessage('支付结果确认中，请稍后在订单详情查看；托管回调到达前不会产生新状态。')
      return
    }
    timerRef.current = setTimeout(() => {
      void pollPaid(remaining - 1)
    }, POLL_INTERVAL_MS)
  }

  /** 拉起微信支付；重试复用同一幂等键，避免同一订单生成两笔代收 */
  async function handlePay(): Promise<void> {
    if (!WECHAT_PAY_ENABLED || paying) return
    setError('')
    setMessage('')
    setPaying(true)
    try {
      const payParams = await getWechatPayParams(orderNo, idemKeyRef.current)
      if (!payParams.timeStamp || !payParams.nonceStr || !payParams.package || !payParams.paySign) {
        throw new Error('支付参数不完整，请稍后重试')
      }
      await Taro.requestPayment({
        timeStamp: payParams.timeStamp,
        nonceStr: payParams.nonceStr,
        package: payParams.package,
        signType: payParams.signType ?? 'RSA',
        paySign: payParams.paySign,
      })
      setMessage('支付已受理，正在确认托管入账…')
      await pollPaid(POLL_MAX_TIMES)
    } catch (err) {
      const errMsg = (err as { errMsg?: string } | undefined)?.errMsg ?? ''
      if (err instanceof ApiError && err.status === 503) {
        setError('在线支付暂未开放（R1 闸门关闭或托管方未配置），请使用网页端或联系客服完成支付。')
      } else if (errMsg.includes('cancel')) {
        setError('已取消支付，可重新发起；取消不会产生新订单状态。')
      } else {
        setError(err instanceof Error ? err.message : '支付未完成，请稍后重试')
      }
    } finally {
      setPaying(false)
    }
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>微信支付</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>订单 {orderNo}</Text>

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>支付说明</Text>
        <Text style={textStyle}>课时费由托管方代收并进入第三方托管账户，不直接打给教师。</Text>
        <Text style={mutedStyle}>
          支付结果以托管方回调为准；若提示「处理中」，请稍后打开订单详情查看状态。
        </Text>

        {!WECHAT_PAY_ENABLED ? (
          <View style={warnBannerStyle}>
            <Text>在线支付未开启（R1 闸门关闭），请使用网页端或联系客服完成支付。</Text>
          </View>
        ) : null}

        {message ? (
          <View style={paid ? successBannerStyle : warnBannerStyle}>
            <Text>{message}</Text>
          </View>
        ) : null}
        {error ? (
          <View style={errorBannerStyle}>
            <Text>{error}</Text>
          </View>
        ) : null}

        <View style={{ marginTop: '24rpx' }}>
          <Button
            type='primary'
            disabled={!WECHAT_PAY_ENABLED || paying || paid}
            onClick={() => void handlePay()}
          >
            {paid ? '已支付' : paying ? '支付中…' : '立即支付'}
          </Button>
        </View>

        <View style={{ marginTop: '20rpx' }}>
          <Button
            size='mini'
            style={ghostButtonStyle}
            onClick={() => openPage(buildPageUrl('/pages/parent/order-detail', { orderNo }))}
          >
            查看订单详情
          </Button>
        </View>
      </View>
    </View>
  )
}
