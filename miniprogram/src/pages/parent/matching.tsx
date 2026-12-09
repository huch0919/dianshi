/**
 * 智能匹配页（T031）：无 demandNo 时先列名下有效建档供选择；发起 createMatch。
 * 候选不足（409）时读取 ApiError.details 的 insufficientReason/relaxable，并给出放宽入口（衔接 T033）。
 */
import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import {
  createMatch,
  listDemands,
  type DemandSummary,
  type MatchResponse,
  type RelaxableCondition,
} from '../../api/client'
import { ApiError } from '../../core/http'
import { buildPageUrl, openPage, readPageParams, requireSession } from '../../core/page'
import { newIdempotencyKey } from '../../core/uuid'
import CandidateCard from '../../components/CandidateCard'
import EmptyState from '../../components/EmptyState'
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
  textStyle,
  warnBannerStyle,
} from '../../components/ui'

const GRADE_LABELS: Record<string, string> = {
  PRIMARY: '小学',
  JUNIOR: '初中',
  SENIOR: '高中',
  ADULT: '成人',
}

export default function MatchingPage() {
  const [params] = useState(() => readPageParams())
  const [demandNo, setDemandNo] = useState(params.demandNo ?? '')
  const [demands, setDemands] = useState<DemandSummary[]>([])
  const [loading, setLoading] = useState(true)
  const [matching, setMatching] = useState(false)
  const [pageError, setPageError] = useState('')
  const [matchError, setMatchError] = useState('')
  const [match, setMatch] = useState<MatchResponse | null>(null)
  const [insufficient, setInsufficient] = useState<{ reason: string; relaxable: RelaxableCondition[] } | null>(null)
  const idemKeyRef = useRef<string>(newIdempotencyKey())

  /** 发起匹配；网络失败复用同一幂等键，业务失败后换新键 */
  const runMatch = useCallback(async (targetNo: string) => {
    if (!targetNo) return
    setMatching(true)
    setMatchError('')
    setInsufficient(null)
    setMatch(null)
    try {
      const result = await createMatch({ demandNo: targetNo, limit: 5 }, idemKeyRef.current)
      setMatch(result)
      if (result.candidates.length < 3) {
        setMatchError(`本次仅返回 ${result.candidates.length} 位候选，少于最低 3 位。`)
      }
    } catch (err) {
      if (!(err instanceof ApiError && err.retryable)) {
        idemKeyRef.current = newIdempotencyKey()
      }
      if (err instanceof ApiError && err.status === 409) {
        const detail = (err.details ?? {}) as { insufficientReason?: unknown; relaxable?: unknown }
        const relaxable = Array.isArray(detail.relaxable) ? (detail.relaxable as RelaxableCondition[]) : []
        setInsufficient({
          reason: typeof detail.insufficientReason === 'string' ? detail.insufficientReason : err.message,
          relaxable,
        })
      } else {
        setMatchError(err instanceof Error ? err.message : '匹配失败，请稍后重试')
      }
    } finally {
      setMatching(false)
    }
  }, [])

  useEffect(() => {
    if (!requireSession()) return
    void (async () => {
      setLoading(true)
      setPageError('')
      try {
        const list = await listDemands()
        setDemands(list)
        if (params.demandNo) {
          await runMatch(params.demandNo)
        }
      } catch (err) {
        setPageError(err instanceof Error ? err.message : '档案加载失败，请稍后重试')
      } finally {
        setLoading(false)
      }
    })()
  }, [params.demandNo, runMatch])

  /** 选择档案：换新幂等键（不同请求语义），随后立即匹配 */
  const selectDemand = useCallback(
    async (no: string) => {
      if (!no) return
      setDemandNo(no)
      idemKeyRef.current = newIdempotencyKey()
      await runMatch(no)
    },
    [runMatch]
  )

  const selected = demands.find((item) => item.demandNo === demandNo)

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>智能匹配</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        排序只由匹配强度与信用积分决定，不接受任何付费或人工置顶输入。
      </Text>

      {loading ? (
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载孩子档案…</Text>
        </View>
      ) : null}

      {!loading && pageError ? (
        <ErrorState
          title='档案加载失败'
          description={pageError}
          actionText='重试'
          onAction={() => {
            void (async () => {
              setLoading(true)
              setPageError('')
              try {
                const list = await listDemands()
                setDemands(list)
              } catch (err) {
                setPageError(err instanceof Error ? err.message : '档案加载失败，请稍后重试')
              } finally {
                setLoading(false)
              }
            })()
          }}
        />
      ) : null}

      {!loading && !pageError && !demandNo ? (
        demands.length === 0 ? (
          <EmptyState
            title='还没有可匹配的档案'
            description='匹配前需要先为孩子建档。完成建档后回到本页选择档案即可发起匹配。'
            actionText='去建档'
            onAction={() => openPage('/pages/parent/demand-form')}
          />
        ) : (
          <View style={cardStyle}>
            <Text style={cardTitleStyle}>请选择要发起匹配的孩子档案</Text>
            {demands.map((item) => (
              <View
                key={item.demandNo}
                style={{
                  paddingTop: '16rpx',
                  paddingBottom: '16rpx',
                  borderBottom: '1rpx dashed #e5e6eb',
                }}
              >
                <Text style={textStyle}>
                  {item.studentNo} · {GRADE_LABELS[item.gradeBand] ?? item.gradeBand} ·{' '}
                  {item.weakSubjects.join(' / ') || '-'}
                </Text>
                <Text style={mutedStyle}>
                  档案 {item.demandNo} · v{item.version} · {item.mode}
                </Text>
                <View style={{ marginTop: '12rpx' }}>
                  <Button type='primary' size='mini' onClick={() => void selectDemand(item.demandNo)}>
                    用该档案匹配
                  </Button>
                </View>
              </View>
            ))}
            <View style={{ marginTop: '24rpx' }}>
              <Button
                size='mini'
                style={ghostButtonStyle}
                onClick={() => openPage('/pages/parent/demand-form')}
              >
                新建建档
              </Button>
            </View>
          </View>
        )
      ) : null}

      {!loading && !pageError && demandNo ? (
        <View>
          <View style={cardStyle}>
            <Text style={cardTitleStyle}>当前档案</Text>
            <Text style={textStyle}>
              {selected ? `${selected.studentNo} · ${GRADE_LABELS[selected.gradeBand] ?? selected.gradeBand}` : demandNo}
            </Text>
            <Text style={mutedStyle}>档案编号 {demandNo}</Text>
            {demands.length > 1 ? (
              <View style={{ display: 'flex', flexDirection: 'row', flexWrap: 'wrap', marginTop: '16rpx' }}>
                {demands
                  .filter((item) => item.demandNo !== demandNo)
                  .map((item) => (
                    <Button
                      key={item.demandNo}
                      size='mini'
                      style={{ ...ghostButtonStyle, marginRight: '16rpx', marginBottom: '12rpx' }}
                      disabled={matching}
                      onClick={() => void selectDemand(item.demandNo)}
                    >
                      切换到 {item.studentNo}
                    </Button>
                  ))}
              </View>
            ) : null}
            <View style={{ marginTop: '16rpx' }}>
              <Button type='primary' size='mini' disabled={matching} onClick={() => void runMatch(demandNo)}>
                {matching ? '匹配中…' : '重新匹配'}
              </Button>
            </View>
          </View>

          {insufficient ? (
            <View style={{ ...cardStyle, border: '1rpx solid #f0a020', backgroundColor: '#fff7e8' }}>
              <Text style={cardTitleStyle}>候选教师不足</Text>
              <Text style={{ ...textStyle, color: '#b26a00' }}>{insufficient.reason}</Text>
              {insufficient.relaxable.length > 0 ? (
                <View style={{ marginTop: '16rpx' }}>
                  <Text style={{ ...textStyle, fontWeight: 600 }}>可放宽条件</Text>
                  {insufficient.relaxable.map((item) => (
                    <Text key={item.code} style={mutedStyle}>
                      {item.code}：{item.currentValue} → {item.suggestedValue}（预计新增 {item.estimatedNewCandidates} 位）
                    </Text>
                  ))}
                  <View style={{ marginTop: '20rpx' }}>
                    <Button
                      type='primary'
                      size='mini'
                      onClick={() =>
                        openPage(
                          buildPageUrl('/pages/parent/relax-match', {
                            demandNo,
                            relaxable: JSON.stringify(insufficient.relaxable),
                          })
                        )
                      }
                    >
                      去放宽条件
                    </Button>
                  </View>
                </View>
              ) : (
                <Text style={{ ...mutedStyle, marginTop: '12rpx' }}>
                  当前条件下暂无建议放宽项，可调整学段或薄弱科目后重试。
                </Text>
              )}
            </View>
          ) : null}

          {matchError ? (
            <View style={errorBannerStyle}>
              <Text>{matchError}</Text>
            </View>
          ) : null}

          {match ? (
            <View>
              <Text style={mutedStyle}>
                匹配单号 {match.matchNo} · 权重版本 {match.weightVersion} · 共 {match.candidates.length} 位候选
              </Text>
              {match.candidates.map((candidate) => (
                <CandidateCard key={candidate.teacherNo} candidate={candidate}>
                  <Button
                    type='primary'
                    size='mini'
                    style={{ marginRight: '16rpx', marginBottom: '12rpx' }}
                    onClick={() =>
                      openPage(
                        buildPageUrl('/pages/parent/rationale', {
                          matchNo: match.matchNo,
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
                          matchNo: match.matchNo,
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
                </CandidateCard>
              ))}
              {match.candidates.length === 0 ? (
                <EmptyState
                  title='暂无候选教师'
                  description='可以稍后重试，或先调整孩子档案中的时段与科目。'
                  actionText='重新匹配'
                  onAction={() => void runMatch(demandNo)}
                />
              ) : null}
            </View>
          ) : null}

          {!match && !insufficient && !matchError && matching ? (
            <View style={cardStyle}>
              <Text style={textStyle}>正在为你匹配教师…</Text>
            </View>
          ) : null}

          <View style={{ ...warnBannerStyle, marginTop: '12rpx' }}>
            <Text>候选不足时可放宽条件重试；放宽只影响本次匹配，不改写档案版本。</Text>
            <Text style={{ ...badgeStyle, marginTop: '8rpx' }}>排序不含付费因子</Text>
          </View>
        </View>
      ) : null}
    </View>
  )
}
