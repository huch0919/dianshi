/**
 * 一键求助页（T069，FR-118 / SC-105）。
 * 深链入口（`/pages/common/sos?lessonNo=...`）与悬浮按钮并存：无论从哪进入，
 * 确认后都立即调用对应角色的求助端点；定位失败不影响受理（FR-119）。
 */
import { useCallback, useState } from 'react'
import { Button, Input, Text, View } from '@tarojs/components'
import Taro from '@tarojs/taro'
import { triggerSos, type AccountRole, type SosRecord } from '../../api/client'
import { restoreSession } from '../../core/auth'
import { getLocationSafely } from '../../core/location'
import { backHome, readPageParams } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import { cardStyle, cardTitleStyle, inputStyle, mutedStyle, pageStyle, pageTitleStyle, successBannerStyle, textStyle, warnBannerStyle } from '../../components/ui'

export default function SosPage() {
  const [params] = useState(() => readPageParams())
  const role: AccountRole = restoreSession() === 'TEACHER' ? 'TEACHER' : 'GUARDIAN'
  const [lessonNo, setLessonNo] = useState(params.lessonNo ?? '')
  const [submitting, setSubmitting] = useState(false)
  const [result, setResult] = useState<SosRecord | null>(null)
  const [error, setError] = useState('')

  const fire = useCallback(async () => {
    const target = lessonNo.trim()
    if (!target) {
      setError('请先填写课次编号')
      return
    }
    setError('')
    setSubmitting(true)
    try {
      const location = await getLocationSafely(false)
      setResult(await triggerSos(target, role, location, newIdempotencyKey()))
    } catch (err) {
      setError(err instanceof Error ? err.message : '求助提交失败，请重试或拨打客服电话')
    } finally {
      setSubmitting(false)
    }
  }, [lessonNo, role])

  async function confirmAndFire(): Promise<void> {
    const confirm = await Taro.showModal({
      title: '确认发起求助',
      content: '将立即通知家长与运营，并记录当前课次与所在位置。是否继续？',
      confirmText: '发起求助',
      confirmColor: '#cb2634',
    })
    if (confirm.confirm) {
      await fire()
    }
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>一键求助</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        发起后平台与对方会立即收到通知，事件将留痕进入运营队列。如人身安全受到威胁，请优先拨打 110/120。
      </Text>

      {result ? (
        <View style={cardStyle}>
          <Text style={cardTitleStyle}>求助已受理</Text>
          <View style={successBannerStyle}>
            <Text>求助编号：{result.sosNo ?? '-'}</Text>
            <Text>通知结果：家长{result.notifiedGuardian ? '已通知' : '不适用'}；运营{result.notifiedOps ? '已通知' : '待通知'}</Text>
          </View>
          <Text style={mutedStyle}>请保持手机畅通；需要补充说明可联系客服，或在安全中心查看事件记录。</Text>
        </View>
      ) : (
        <View style={cardStyle}>
          <Text style={cardTitleStyle}>关联课次</Text>
          {params.lessonNo ? (
            <Text style={textStyle}>课次编号：{params.lessonNo}</Text>
          ) : (
            <Input
              style={inputStyle}
              value={lessonNo}
              placeholder='请输入正在进行的课次编号'
              onInput={(event) => setLessonNo(event.detail.value)}
            />
          )}

          {error ? (
            <View style={warnBannerStyle}>
              <Text>{error}</Text>
            </View>
          ) : null}

          <View style={{ marginTop: '24rpx' }}>
            <Button type='warn' disabled={submitting} onClick={() => void confirmAndFire()}>
              {submitting ? '提交中…' : '发起求助'}
            </Button>
          </View>
          <Text style={{ ...mutedStyle, marginTop: '12rpx' }}>
            未授权定位也可以求助，平台会按「无定位来源」如实记录，不影响受理。
          </Text>
        </View>
      )}

      <Button size='mini' style={{ marginTop: '8rpx' }} onClick={backHome}>
        返回首页
      </Button>
    </View>
  )
}
