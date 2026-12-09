/**
 * 教师我的收入（T052 / FR-113）。
 *
 * 数据源 `GET /v1/teacher/earnings`（与 Web 完全同源）：
 * 只展示后端返回的台账行（课时金额/平台服务费/到手）与期内到手合计，
 * MUST NOT 在前端新增或推算任何费用项；分转元仅做展示格式化。
 */
import { useCallback, useEffect, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import { getTeacherEarnings, type EarningsPage } from '../../api/client'
import { openPage, requireSession } from '../../core/page'
import EmptyState from '../../components/EmptyState'
import ErrorState from '../../components/ErrorState'
import {
  badgeStyle,
  cardStyle,
  cardTitleStyle,
  ghostButtonStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  textStyle,
} from '../../components/ui'

function fenToYuan(fen: number | null | undefined): string {
  if (typeof fen !== 'number' || !Number.isFinite(fen)) return '-'
  return (fen / 100).toFixed(2)
}

function formatDateTime(value: string | null | undefined): string {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n: number): string => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(
    date.getMinutes()
  )}`
}

export default function TeacherEarningsPage() {
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [page, setPage] = useState<EarningsPage | null>(null)

  const load = useCallback(async () => {
    setLoading(true)
    setError('')
    try {
      setPage(await getTeacherEarnings(undefined, { silent: true }))
    } catch (err) {
      setError(err instanceof Error ? err.message : '收入明细加载失败，请稍后重试')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    if (!requireSession()) return
    void load()
  }, [load])

  const items = page?.items ?? []

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>我的收入</Text>

      {loading ? (
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载收入明细…</Text>
        </View>
      ) : null}

      {!loading && error ? (
        <ErrorState title='收入明细加载失败' description={error} actionText='重试' onAction={load} />
      ) : null}

      {!loading && !error && page ? (
        <View>
          <View style={{ ...cardStyle, backgroundColor: '#f4f8ff' }}>
            <Text style={cardTitleStyle}>期内到手合计</Text>
            <Text style={{ ...textStyle, fontSize: '48rpx', fontWeight: 600 }}>¥{fenToYuan(page.periodNetTotal)}</Text>
            <Text style={mutedStyle}>共 {items.length} 条结算台账；家长确认消课后 T+1 结算，金额以服务端为准。</Text>
          </View>

          {items.length === 0 ? (
            <EmptyState
              title='暂无结算记录'
              description='家长确认消课后 T+1 生成结算台账，记录会显示在这里。'
              actionText='返回我的课次'
              onAction={() => openPage('/pages/teacher/lessons')}
            />
          ) : (
            items.map((item) => (
              <View key={item.ledgerNo ?? item.lessonNo ?? item.settledAt} style={cardStyle}>
                <View style={{ display: 'flex', flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' }}>
                  <Text style={{ ...textStyle, fontWeight: 600 }}>到手 ¥{fenToYuan(item.netAmount)}</Text>
                  <Text style={badgeStyle}>已结算</Text>
                </View>
                <Text style={textStyle}>课时金额：¥{fenToYuan(item.grossAmount)}</Text>
                <Text style={textStyle}>平台服务费：-¥{fenToYuan(item.platformFee)}</Text>
                <Text style={mutedStyle}>结算时间 {formatDateTime(item.settledAt)}</Text>
                <Text style={mutedStyle}>台账 {item.ledgerNo ?? '-'} · 课次 {item.lessonNo ?? '-'}</Text>
              </View>
            ))
          )}
        </View>
      ) : null}

      <View style={{ marginTop: '12rpx' }}>
        <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => void load()}>
          刷新
        </Button>
        <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => openPage('/pages/teacher/lessons')}>
          我的课次
        </Button>
        <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/teacher/home')}>
          返回工作台
        </Button>
      </View>
    </View>
  )
}
