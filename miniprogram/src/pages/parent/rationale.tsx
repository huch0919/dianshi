/**
 * 推荐理由页（T032）：完整呈现六项理由，并支持「为什么推荐他」追问。
 * 追问调用与首次展示相同的 explain 端点；页面会比对两次结果，确认一致性（FR-107）。
 */
import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import { explainRecommendation, type Explanation } from '../../api/client'
import { buildPageUrl, openPage, readPageParams, requireSession } from '../../core/page'
import EmptyState from '../../components/EmptyState'
import ErrorState from '../../components/ErrorState'
import ReasonPanel from '../../components/ReasonPanel'
import {
  cardStyle,
  ghostButtonStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  successBannerStyle,
  textStyle,
  warnBannerStyle,
  errorBannerStyle,
} from '../../components/ui'

/** 理由签名：用于比对「追问结果」与「首次展示」是否一致 */
function signature(explanation: Explanation): string {
  return explanation.reasons
    .map((item) => `${item.featureCode}|${item.weightBps}|${item.contribution}|${item.evidence}`)
    .join('||')
}

export default function RationalePage() {
  const [params] = useState(() => readPageParams())
  const matchNo = params.matchNo ?? ''
  const teacherNo = params.teacherNo ?? ''

  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [explanation, setExplanation] = useState<Explanation | null>(null)
  const [following, setFollowing] = useState(false)
  const [followMessage, setFollowMessage] = useState('')
  const [followOk, setFollowOk] = useState(false)
  const firstSignatureRef = useRef<string>('')

  const load = useCallback(async () => {
    setLoading(true)
    setError('')
    try {
      const data = await explainRecommendation(matchNo, teacherNo)
      setExplanation(data)
      firstSignatureRef.current = signature(data)
    } catch (err) {
      setError(err instanceof Error ? err.message : '推荐理由加载失败，请稍后重试')
    } finally {
      setLoading(false)
    }
  }, [matchNo, teacherNo])

  useEffect(() => {
    if (!requireSession()) return
    if (!matchNo || !teacherNo) {
      setLoading(false)
      return
    }
    void load()
  }, [load, matchNo, teacherNo])

  if (!matchNo || !teacherNo) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>推荐理由</Text>
        <EmptyState
          title='缺少匹配单或教师信息'
          description='请从匹配结果页选择一位教师后再查看推荐理由。'
          actionText='去匹配'
          onAction={() => openPage('/pages/parent/matching')}
        />
      </View>
    )
  }

  /** 追问「为什么推荐他」：与首次展示使用同一接口与同一匹配单 */
  async function askWhy(): Promise<void> {
    setFollowing(true)
    setFollowMessage('')
    setFollowOk(false)
    try {
      const data = await explainRecommendation(matchNo, teacherNo)
      setExplanation(data)
      const same = signature(data) === firstSignatureRef.current
      setFollowOk(same)
      setFollowMessage(
        same
          ? '本次追问结果与首次展示一致（同一匹配单、同一教师、同一数据快照）。'
          : '本次追问结果与首次展示存在差异，可重试或联系客服核对。'
      )
    } catch (err) {
      setFollowOk(false)
      setFollowMessage(err instanceof Error ? err.message : '追问失败，请稍后重试')
    } finally {
      setFollowing(false)
    }
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>推荐理由</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        教师 {teacherNo} · 匹配单 {matchNo}
      </Text>

      {loading ? (
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载结构化理由…</Text>
        </View>
      ) : null}

      {!loading && error ? (
        <ErrorState title='推荐理由加载失败' description={error} actionText='重试' onAction={load} />
      ) : null}

      {!loading && !error && explanation ? (
        <View style={cardStyle}>
          <ReasonPanel reasons={explanation.reasons} totalScore={explanation.totalScore} title='六项匹配理由' />
          {explanation.coldStart ? (
            <View style={warnBannerStyle}>
              <Text>部分特征数据不足，已使用中性分参与排序。</Text>
            </View>
          ) : null}

          <View style={{ marginTop: '20rpx' }}>
            <Button type='primary' size='mini' disabled={following} onClick={() => void askWhy()}>
              {following ? '追问中…' : '为什么推荐他'}
            </Button>
          </View>

          {followMessage ? (
            <View style={followOk ? successBannerStyle : errorBannerStyle}>
              <Text>{followMessage}</Text>
            </View>
          ) : null}

          <Text style={{ ...mutedStyle, marginTop: '12rpx' }}>
            理由包含命中特征、权重与贡献值；窄屏下逐项完整展示，不做删减。
          </Text>
        </View>
      ) : null}

      <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
        <Button
          size='mini'
          style={{ ...ghostButtonStyle, marginRight: '20rpx' }}
          onClick={() =>
            openPage(buildPageUrl('/pages/parent/matching', { demandNo: params.demandNo ?? '' }))
          }
        >
          返回匹配结果
        </Button>
        <Button
          size='mini'
          style={ghostButtonStyle}
          onClick={() =>
            openPage(
              buildPageUrl('/pages/parent/trial-booking', {
                demandNo: params.demandNo ?? '',
                teacherNo,
                matchNo,
              })
            )
          }
        >
          去预约试课
        </Button>
      </View>
    </View>
  )
}
