/**
 * 课程评价页（T038）：四维评分（1–5），一单一评（重复由服务端 409 拦截）。
 * 评价绑定已消课订单；页面展示评价权重说明与不可修改例外，便于家长理解口径。
 */
import { useRef, useState } from 'react'
import { Button, Text, Textarea, View } from '@tarojs/components'
import { reviewTrial, type FourDimensionScores, type Review, type ReviewerRole } from '../../api/client'
import { ApiError } from '../../core/http'
import { openPage, readPageParams } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import EmptyState from '../../components/EmptyState'
import {
  badgeStyle,
  cardStyle,
  cardTitleStyle,
  chipActiveStyle,
  chipStyle,
  errorBannerStyle,
  fieldStyle,
  labelStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  successBannerStyle,
  textareaStyle,
  textStyle,
  warnBannerStyle,
} from '../../components/ui'

type DimensionKey = keyof FourDimensionScores

const DIMENSIONS: { key: DimensionKey; label: string }[] = [
  { key: 'clarity', label: '讲得清楚' },
  { key: 'patience', label: '有耐心' },
  { key: 'effectiveness', label: '效果可感知' },
  { key: 'punctuality', label: '守时与沟通' },
]

const ROLE_OPTIONS: { value: ReviewerRole; label: string }[] = [
  { value: 'GUARDIAN', label: '家长评价' },
  { value: 'STUDENT', label: '学生评价' },
]

const SCORE_VALUES = [1, 2, 3, 4, 5]

function defaultScores(): FourDimensionScores {
  return { clarity: 5, patience: 5, effectiveness: 5, punctuality: 5 }
}

export default function ReviewPage() {
  const [params] = useState(() => readPageParams())
  const trialNo = params.trialNo ?? ''

  const [role, setRole] = useState<ReviewerRole>('GUARDIAN')
  const [scores, setScores] = useState<FourDimensionScores>(defaultScores())
  const [content, setContent] = useState('')
  const [proxyByGuardian, setProxyByGuardian] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState('')
  const [result, setResult] = useState<Review | null>(null)
  const keysRef = useRef<Record<string, string>>({
    GUARDIAN: newIdempotencyKey(),
    STUDENT: newIdempotencyKey(),
  })

  if (!trialNo) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>课程评价</Text>
        <EmptyState
          title='缺少试课编号'
          description='评价需绑定已完成的试课。可先匹配教师并完成试课，再从预约成功页进入评价。'
          actionText='去匹配'
          onAction={() => openPage('/pages/parent/matching')}
        />
      </View>
    )
  }

  function setScore(key: DimensionKey, value: number): void {
    setScores((prev) => ({ ...prev, [key]: value }))
  }

  async function submit(): Promise<void> {
    setError('')
    if (role !== 'GUARDIAN' && role !== 'STUDENT') {
      setError('请选择评价角色')
      return
    }
    setSubmitting(true)
    try {
      const review = await reviewTrial(
        trialNo,
        {
          reviewerRole: role,
          scores: { ...scores },
          content: content.trim() || undefined,
          proxyByGuardian: role === 'STUDENT' && proxyByGuardian ? true : undefined,
        },
        keysRef.current[role]
      )
      setResult(review)
      setError('')
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        keysRef.current[role] = newIdempotencyKey()
      }
      if (err instanceof ApiError && err.status === 409) {
        setError(`该角色已评价过本次试课（一单一评），重复提交已被服务端拦截：${err.message}`)
      } else {
        setError(err instanceof Error ? err.message : '评价提交失败，请稍后重试')
      }
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>课程评价</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        试课编号 {trialNo} · 家长与学生分别评分，教师端同步可见。
      </Text>

      {result ? (
        <View style={cardStyle}>
          <Text style={cardTitleStyle}>评价已提交</Text>
          <View style={successBannerStyle}>
            <Text>评价已保存，感谢你的反馈。</Text>
          </View>
          <Text style={textStyle}>评价编号：{result.reviewNo ?? '-'}</Text>
          <Text style={textStyle}>评价角色：{result.reviewerRole ?? role}</Text>
          <Text style={textStyle}>评价权重：{((result.weightBps ?? 0) / 100).toFixed(0)}%</Text>
          <Text style={textStyle}>提交时间：{result.createdAt ?? '-'}</Text>
          {result.proxyFlag ? <Text style={mutedStyle}>本评价由家长代评（学生未满 12 岁）。</Text> : null}
          <View style={{ marginTop: '24rpx' }}>
            <Button type='primary' size='mini' onClick={() => openPage('/pages/parent/home')}>
              返回首页
            </Button>
          </View>
        </View>
      ) : (
        <View style={cardStyle}>
          <Text style={cardTitleStyle}>评分角色</Text>
          <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
            {ROLE_OPTIONS.map((option) => (
              <View
                key={option.value}
                style={role === option.value ? chipActiveStyle : chipStyle}
                onClick={() => setRole(option.value)}
              >
                <Text>{option.label}</Text>
              </View>
            ))}
          </View>

          {role === 'STUDENT' ? (
            <View
              style={{ display: 'flex', flexDirection: 'row', alignItems: 'center', marginTop: '8rpx' }}
              onClick={() => setProxyByGuardian(!proxyByGuardian)}
            >
              <View
                style={{
                  width: '32rpx',
                  height: '32rpx',
                  marginRight: '16rpx',
                  borderRadius: '6rpx',
                  border: '1rpx solid #165dff',
                  backgroundColor: proxyByGuardian ? '#165dff' : '#ffffff',
                }}
              />
              <Text style={textStyle}>家长代评（学生未满 12 岁）</Text>
            </View>
          ) : null}

          {DIMENSIONS.map((dimension) => (
            <View key={dimension.key} style={fieldStyle}>
              <Text style={labelStyle}>{dimension.label}</Text>
              <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
                {SCORE_VALUES.map((value) => (
                  <View
                    key={value}
                    style={scores[dimension.key] === value ? chipActiveStyle : chipStyle}
                    onClick={() => setScore(dimension.key, value)}
                  >
                    <Text>{value} 分</Text>
                  </View>
                ))}
              </View>
            </View>
          ))}

          <View style={fieldStyle}>
            <Text style={labelStyle}>补充评价（选填，最多 1000 字）</Text>
            <Textarea
              style={textareaStyle}
              value={content}
              maxlength={1000}
              placeholder='可补充课堂表现、沟通与效果等'
              onInput={(event) => setContent(event.detail.value)}
            />
          </View>

          {error ? (
            <View style={errorBannerStyle}>
              <Text>{error}</Text>
            </View>
          ) : null}

          <Button type='primary' disabled={submitting} onClick={() => void submit()}>
            {submitting ? '提交中…' : '提交评价'}
          </Button>
          <Text style={{ ...mutedStyle, marginTop: '16rpx' }}>
            网络失败可重试，不会重复提交；同一角色对同一试课只能评价一次。
          </Text>
        </View>
      )}

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>评价权重说明</Text>
        <Text style={textStyle}>
          三方评价权重：家长 40%、学生 30%、教师 30%（以服务端返回的 weightBps 为准）。权重由平台依据
          防刷与履约规则计算并落库，异常评价会被降权，处置记录可追溯。
        </Text>
        <View style={warnBannerStyle}>
          <Text>
            评价绑定已消课订单，一单一评；提交后不可修改，重复提交会被服务端拦截。如对降权处置有异议，
            可在订单详情联系客服复核。
          </Text>
        </View>
        <View style={{ marginTop: '12rpx' }}>
          <Text style={badgeStyle}>评价真实性 · 原则 V</Text>
        </View>
      </View>
    </View>
  )
}
