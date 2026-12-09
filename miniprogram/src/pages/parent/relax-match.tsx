/**
 * 放宽条件页（T033）：展示服务端返回的放宽建议，勾选后一键重匹配。
 * 重要语义：放宽只作用于本次匹配检索，不改写需求档案版本（FR-108）。
 */
import { useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import {
  createMatch,
  type Candidate,
  type MatchResponse,
  type RelaxOverrides,
  type RelaxableCondition,
  type RelaxableCode,
} from '../../api/client'
import { ApiError } from '../../core/http'
import { buildPageUrl, openPage, readPageParams } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import CandidateCard from '../../components/CandidateCard'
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
  textStyle,
  warnBannerStyle,
} from '../../components/ui'

const RELAX_LABELS: Record<RelaxableCode, string> = {
  DISTANCE: '距离',
  TIME: '时段',
  STYLE: '风格',
  BUDGET: '预算',
  ONLINE: '授课模式',
}

/** 全周宽时段：任意教师可授课时段都与之有交集 */
const ALL_WEEK_WIDE = [1, 2, 3, 4, 5, 6, 7].map((day) => ({
  dayOfWeek: day,
  startTime: '08:00',
  endTime: '22:00',
}))

/** 解析长度文案（「10 公里」/「10000 米」）为米 */
function parseLengthMeters(text: string): number | null {
  const km = /([\d.]+)\s*(公里|km)/i.exec(text)
  if (km) {
    const value = Number.parseFloat(km[1])
    if (Number.isFinite(value) && value > 0) return Math.round(value * 1000)
  }
  const meters = /([\d.]+)\s*米/.exec(text)
  if (meters) {
    const value = Number.parseFloat(meters[1])
    if (Number.isFinite(value) && value > 0) return Math.round(value)
  }
  return null
}

/** 解析预算文案（「320 元」/「30000 分」）为分 */
function parseBudgetFen(text: string): number | null {
  const yuan = /([\d.]+)\s*元/.exec(text)
  if (yuan) {
    const value = Number.parseFloat(yuan[1])
    if (Number.isFinite(value) && value > 0) return Math.round(value * 100)
  }
  const fen = /([\d.]+)\s*分/.exec(text)
  if (fen) {
    const value = Number.parseFloat(fen[1])
    if (Number.isFinite(value) && value > 0) return Math.round(value)
  }
  return null
}

/** 把勾选建议合并为 relaxOverrides（未识别的建议忽略） */
function buildOverrides(conditions: RelaxableCondition[]): RelaxOverrides {
  const overrides: RelaxOverrides = {}
  for (const item of conditions) {
    switch (item.code) {
      case 'DISTANCE': {
        const meters = parseLengthMeters(item.suggestedValue)
        if (meters !== null) overrides.radiusMeters = meters
        break
      }
      case 'TIME': {
        overrides.timeSlots = ALL_WEEK_WIDE.map((slot) => ({ ...slot }))
        break
      }
      case 'STYLE': {
        overrides.styleTags = []
        break
      }
      case 'BUDGET': {
        const fen = parseBudgetFen(item.suggestedValue)
        if (fen !== null) overrides.budgetMax = fen
        break
      }
      case 'ONLINE': {
        overrides.onlineOnly = true
        break
      }
    }
  }
  return overrides
}

/** 安全解析路由中的 relaxable JSON（兼容参数被再次编码的情况） */
function parseRelaxable(raw: string | undefined): RelaxableCondition[] {
  if (!raw) return []
  let parsed: unknown
  try {
    parsed = JSON.parse(raw) as unknown
  } catch {
    try {
      parsed = JSON.parse(decodeURIComponent(raw)) as unknown
    } catch {
      return []
    }
  }
  if (!Array.isArray(parsed)) return []
  return parsed.filter((item): item is RelaxableCondition => {
    if (!item || typeof item !== 'object') return false
    const value = item as Partial<RelaxableCondition>
    return (
      typeof value.code === 'string' &&
      typeof value.currentValue === 'string' &&
      typeof value.suggestedValue === 'string' &&
      typeof value.estimatedNewCandidates === 'number'
    )
  })
}

export default function RelaxMatchPage() {
  const [params] = useState(() => readPageParams())
  const demandNo = params.demandNo ?? ''
  const conditions = parseRelaxable(params.relaxable)
  const [selectedCodes, setSelectedCodes] = useState<string[]>(conditions.map((item) => item.code))
  const [matching, setMatching] = useState(false)
  const [match, setMatch] = useState<MatchResponse | null>(null)
  const [error, setError] = useState('')
  const [idemKey, setIdemKey] = useState(() => newIdempotencyKey())

  if (!demandNo) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>放宽条件</Text>
        <EmptyState
          title='缺少需求档案编号'
          description='请先选择孩子档案并完成一次匹配，再查看可放宽条件。'
          actionText='去匹配'
          onAction={() => openPage('/pages/parent/matching')}
        />
      </View>
    )
  }

  if (conditions.length === 0) {
    return (
      <View style={pageStyle}>
        <Text style={pageTitleStyle}>放宽条件</Text>
        <EmptyState
          title='暂无可放宽的建议'
          description='可以返回匹配页调整孩子档案中的时段、预算或科目后重新发起匹配。'
          actionText='返回匹配'
          onAction={() => openPage(buildPageUrl('/pages/parent/matching', { demandNo }))}
        />
      </View>
    )
  }

  function toggleCode(code: string): void {
    setSelectedCodes((prev) => (prev.indexOf(code) >= 0 ? prev.filter((item) => item !== code) : [...prev, code]))
  }

  async function rematch(): Promise<void> {
    const chosen = conditions.filter((item) => selectedCodes.indexOf(item.code) >= 0)
    if (chosen.length === 0) {
      setError('请至少勾选一项放宽建议')
      return
    }
    setMatching(true)
    setError('')
    setMatch(null)
    try {
      const result = await createMatch({ demandNo, limit: 5, relaxOverrides: buildOverrides(chosen) }, idemKey)
      setMatch(result)
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        setIdemKey(newIdempotencyKey())
      }
      if (err instanceof ApiError && err.status === 409) {
        setError(`放宽后候选仍不足：${err.message}。可多勾选几项，或返回匹配页调整档案。`)
      } else {
        setError(err instanceof Error ? err.message : '重新匹配失败，请稍后重试')
      }
    } finally {
      setMatching(false)
    }
  }

  function candidateActions(candidate: Candidate) {
    return (
      <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap' }}>
        <Button
          type='primary'
          size='mini'
          style={{ marginRight: '16rpx', marginBottom: '12rpx' }}
          onClick={() =>
            openPage(
              buildPageUrl('/pages/parent/rationale', {
                matchNo: match?.matchNo ?? '',
                teacherNo: candidate.teacherNo,
                demandNo,
              })
            )
          }
        >
          查看推荐理由
        </Button>
        <Button
          size='mini'
          style={{ ...ghostButtonStyle, marginRight: '16rpx', marginBottom: '12rpx' }}
          onClick={() =>
            openPage(
              buildPageUrl('/pages/parent/trial-booking', {
                demandNo,
                teacherNo: candidate.teacherNo,
                matchNo: match?.matchNo ?? '',
                unitPrice: candidate.unitPrice,
              })
            )
          }
        >
          预约试课
        </Button>
        <Button
          size='mini'
          style={{ ...ghostButtonStyle, marginBottom: '12rpx' }}
          onClick={() =>
            openPage(
              buildPageUrl('/pages/parent/order-new', {
                demandNo,
                teacherNo: candidate.teacherNo,
                unitPrice: candidate.unitPrice,
              })
            )
          }
        >
          购买课时包
        </Button>
      </View>
    )
  }

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>放宽条件</Text>
      <View style={warnBannerStyle}>
        <Text>放宽只作用于本次匹配，不改写需求档案版本，也不会修改已保存的档案内容。</Text>
      </View>

      <View style={cardStyle}>
        <Text style={cardTitleStyle}>选择要放宽的条件</Text>
        {conditions.map((item) => {
          const checked = selectedCodes.indexOf(item.code) >= 0
          return (
            <View
              key={item.code}
              style={{
                paddingTop: '16rpx',
                paddingBottom: '16rpx',
                borderBottom: '1rpx dashed #e5e6eb',
              }}
              onClick={() => toggleCode(item.code)}
            >
              <View style={{ display: 'flex', flexDirection: 'row', alignItems: 'center' }}>
                <View
                  style={{
                    width: '32rpx',
                    height: '32rpx',
                    marginRight: '16rpx',
                    borderRadius: '6rpx',
                    border: '1rpx solid #165dff',
                    backgroundColor: checked ? '#165dff' : '#ffffff',
                  }}
                />
                <Text style={{ ...textStyle, fontWeight: 600 }}>
                  {RELAX_LABELS[item.code] ?? item.code}
                </Text>
                <Text style={{ ...badgeStyle, marginLeft: '12rpx' }}>
                  预计新增 {item.estimatedNewCandidates} 位
                </Text>
              </View>
              <Text style={mutedStyle}>
                当前 {item.currentValue} → 建议 {item.suggestedValue}
              </Text>
            </View>
          )
        })}

        {error ? (
          <View style={errorBannerStyle}>
            <Text>{error}</Text>
          </View>
        ) : null}

        <View style={{ marginTop: '24rpx' }}>
          <Button type='primary' size='mini' disabled={matching} onClick={() => void rematch()}>
            {matching ? '匹配中…' : '按所选条件重新匹配'}
          </Button>
        </View>
      </View>

      {match ? (
        <View>
          <Text style={mutedStyle}>
            匹配单号 {match.matchNo} · 权重版本 {match.weightVersion} · 共 {match.candidates.length} 位候选
          </Text>
          {match.candidates.map((candidate) => (
            <CandidateCard key={candidate.teacherNo} candidate={candidate}>
              {candidateActions(candidate)}
            </CandidateCard>
          ))}
          {match.candidates.length === 0 ? (
            <EmptyState
              title='放宽后仍无候选'
              description='可以返回匹配页调整档案，或稍后重试。'
              actionText='返回匹配'
              onAction={() => openPage(buildPageUrl('/pages/parent/matching', { demandNo }))}
            />
          ) : null}
        </View>
      ) : null}

      <Button
        size='mini'
        style={ghostButtonStyle}
        onClick={() => openPage(buildPageUrl('/pages/parent/matching', { demandNo }))}
      >
        返回匹配结果
      </Button>
    </View>
  )
}
