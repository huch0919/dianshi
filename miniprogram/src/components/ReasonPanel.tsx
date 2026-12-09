/**
 * 推荐理由面板（T039）：完整呈现服务端返回的理由项（不删减）。
 * 六项理由由服务端按 featureCode 给出，前端只做展示与「贡献合计」一致性提示。
 */
import { Text, View } from '@tarojs/components'
import type { MatchReason } from '../api/client'
import { badgeStyle, cardTitleStyle, mutedStyle, successBannerStyle, textStyle, warnBannerStyle } from './ui'

export interface ReasonPanelProps {
  /** 服务端返回的结构化理由（首次匹配或追问结果） */
  reasons: MatchReason[]
  /** 总分；提供时展示贡献合计校验 */
  totalScore?: number
  /** 面板标题 */
  title?: string
}

/** 权重基点转百分比文案 */
function weightPercent(weightBps: number): string {
  return `${(weightBps / 100).toFixed(0)}%`
}

export default function ReasonPanel({ reasons, totalScore, title = '推荐理由' }: ReasonPanelProps) {
  const sum = reasons.reduce((acc, item) => acc + item.contribution, 0)
  const consistent = typeof totalScore === 'number' ? sum === totalScore : null

  return (
    <View>
      <Text style={cardTitleStyle}>{title}</Text>
      {reasons.length === 0 ? (
        <Text style={mutedStyle}>暂未返回理由明细，可稍后重试。</Text>
      ) : (
        reasons.map((reason) => (
          <View key={reason.featureCode} style={{ marginBottom: '24rpx' }}>
            <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center' }}>
              <Text style={{ ...textStyle, fontWeight: 600, marginRight: '12rpx' }}>{reason.featureLabel}</Text>
              <Text style={mutedStyle}>
                权重 {weightPercent(reason.weightBps)} · 贡献 {reason.contribution}
              </Text>
              {reason.coldStart ? <Text style={{ ...badgeStyle, marginLeft: '12rpx' }}>数据不足（中性分）</Text> : null}
            </View>
            <Text style={{ ...textStyle, color: '#4e5969' }}>{reason.evidence}</Text>
          </View>
        ))
      )}
      {consistent === true ? (
        <View style={successBannerStyle}>
          <Text>贡献合计与总分一致（{sum} 分）</Text>
        </View>
      ) : null}
      {consistent === false ? (
        <View style={warnBannerStyle}>
          <Text>贡献合计 {sum} 分与总分 {totalScore} 分不一致，可重试或联系客服核对。</Text>
        </View>
      ) : null}
    </View>
  )
}
