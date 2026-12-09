/**
 * 候选教师卡片（T039）：窄屏纵向排布，展示契约 Candidate 的核心信息。
 * 操作按钮由页面通过 children 注入（查看理由/预约试课/购买课时包）。
 */
import type { ReactNode } from 'react'
import { Text, View } from '@tarojs/components'
import type { Candidate, TimeSlot } from '../api/client'
import { badgeStyle, cardStyle, emphasisStyle, mutedStyle, textStyle } from './ui'

export interface CandidateCardProps {
  candidate: Candidate
  /** 页面注入的下一步操作按钮 */
  children?: ReactNode
}

const GRADE_LABELS: Record<string, string> = {
  PRIMARY: '小学',
  JUNIOR: '初中',
  SENIOR: '高中',
  ADULT: '成人',
}

function fenToYuan(fen: number | undefined): string {
  if (typeof fen !== 'number' || !Number.isFinite(fen)) return '-'
  return (fen / 100).toFixed(2)
}

function slotLabel(slot: TimeSlot): string {
  const day =
    typeof slot.dayOfWeek === 'number' && slot.dayOfWeek >= 1 && slot.dayOfWeek <= 7 ? slot.dayOfWeek : 1
  return `周${'一二三四五六日'[day - 1]} ${slot.startTime ?? ''}–${slot.endTime ?? ''}`
}

function distanceLabel(candidate: Candidate): string {
  return typeof candidate.distanceMeters === 'number' ? `${(candidate.distanceMeters / 1000).toFixed(1)} km` : '线上'
}

export default function CandidateCard({ candidate, children }: CandidateCardProps) {
  const slots = candidate.availableSlots ?? []
  return (
    <View style={cardStyle}>
      <View style={{ display: 'flex', flexDirection: 'row', justifyContent: 'space-between', alignItems: 'flex-start' }}>
        <View style={{ flex: 1, marginRight: '16rpx' }}>
          <Text style={{ ...textStyle, fontSize: '32rpx', fontWeight: 600 }}>{candidate.displayName}</Text>
          <Text style={mutedStyle}>
            {candidate.teacherNo} · {candidate.gradeBand ? GRADE_LABELS[candidate.gradeBand] ?? candidate.gradeBand : '-'}
          </Text>
          {candidate.styleTags && candidate.styleTags.length > 0 ? (
            <Text style={mutedStyle}>风格：{candidate.styleTags.join(' / ')}</Text>
          ) : null}
        </View>
        <View style={{ textAlign: 'right' }}>
          <Text style={{ ...emphasisStyle, fontSize: '40rpx' }}>{candidate.totalScore}</Text>
          <Text style={mutedStyle}>匹配分</Text>
        </View>
      </View>

      <View style={{ marginTop: '16rpx' }}>
        <Text style={textStyle}>
          单价 ¥{fenToYuan(candidate.unitPrice)}/课时 · 方式 {distanceLabel(candidate)}
        </Text>
        <Text style={mutedStyle}>信用分 {candidate.creditScore ?? '-'}</Text>
        <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap', marginTop: '8rpx' }}>
          {slots.length === 0 ? (
            <Text style={mutedStyle}>可约时段：-</Text>
          ) : (
            slots.map((slot) => (
              <Text
                key={`${slot.dayOfWeek ?? 0}-${slot.startTime ?? ''}-${slot.endTime ?? ''}`}
                style={{ ...badgeStyle, marginRight: '12rpx', marginBottom: '8rpx' }}
              >
                {slotLabel(slot)}
              </Text>
            ))
          )}
        </View>
      </View>

      {children ? (
        <View
          style={{
            marginTop: '20rpx',
            paddingTop: '20rpx',
            borderTop: '1rpx dashed #d0d3d9',
            display: 'flex',
            flexDirection: 'row',
            flexWrap: 'wrap',
          }}
        >
          {children}
        </View>
      ) : null}
    </View>
  )
}
