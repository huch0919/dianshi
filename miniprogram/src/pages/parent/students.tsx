/**
 * 我的孩子页（T029）：数据源为 GET /v1/demands 的 DemandSummary。
 * 平台没有独立学生档案端点，学生身份内联在需求档案里；改档 = PUT /v1/demands/{demandNo} 生成新版本。
 */
import { useCallback, useEffect, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import { listDemands, type DemandSummary } from '../../api/client'
import { buildPageUrl, openPage, requireSession } from '../../core/page'
import EmptyState from '../../components/EmptyState'
import ErrorState from '../../components/ErrorState'
import {
  badgeStyle,
  cardStyle,
  ghostButtonStyle,
  mutedStyle,
  pageStyle,
  pageTitleStyle,
  textStyle,
} from '../../components/ui'

const GRADE_LABELS: Record<string, string> = {
  PRIMARY: '小学',
  JUNIOR: '初中',
  SENIOR: '高中',
  ADULT: '成人',
}

const MODE_LABELS: Record<string, string> = {
  ONLINE: '线上',
  OFFLINE: '线下',
  EITHER: '线上或线下',
}

/** 改档入口：把摘要字段带进表单，其余明细由家长补填（无单档详情端点） */
function editUrl(item: DemandSummary): string {
  return buildPageUrl('/pages/parent/demand-form', {
    demandNo: item.demandNo,
    studentNo: item.studentNo,
    gradeBand: item.gradeBand,
    weakSubjects: item.weakSubjects.join(','),
    mode: item.mode,
  })
}

export default function StudentsPage() {
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [demands, setDemands] = useState<DemandSummary[]>([])

  const load = useCallback(async () => {
    setLoading(true)
    setError('')
    try {
      setDemands(await listDemands())
    } catch (err) {
      setDemands([])
      setError(err instanceof Error ? err.message : '孩子列表加载失败，请稍后重试')
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    if (!requireSession()) return
    void load()
  }, [load])

  return (
    <View style={pageStyle}>
      <Text style={pageTitleStyle}>我的孩子</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        每位孩子对应一份需求档案；修改档案会生成新版本，旧版本保留用于追溯。
      </Text>

      {loading ? (
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载…</Text>
        </View>
      ) : null}

      {!loading && error ? (
        <ErrorState title='孩子列表加载失败' description={error} actionText='重试' onAction={load} />
      ) : null}

      {!loading && !error ? (
        <View>
          <Button
            type='primary'
            size='mini'
            style={{ marginBottom: '24rpx' }}
            onClick={() => openPage('/pages/parent/demand-form')}
          >
            新建孩子档案
          </Button>

          {demands.length === 0 ? (
            <EmptyState
              title='还没有孩子档案'
              description='先为孩子填写学段、薄弱科目、预算与可上课时段，之后才能发起匹配。'
              actionText='立即建档'
              onAction={() => openPage('/pages/parent/demand-form')}
            />
          ) : (
            demands.map((item) => (
              <View key={item.demandNo} style={cardStyle}>
                <View style={{ display: 'flex', flexDirection: 'row', justifyContent: 'space-between' }}>
                  <Text style={{ ...textStyle, fontSize: '32rpx', fontWeight: 600 }}>{item.studentNo}</Text>
                  <Text style={badgeStyle}>v{item.version}</Text>
                </View>
                <Text style={textStyle}>学段：{GRADE_LABELS[item.gradeBand] ?? item.gradeBand}</Text>
                <Text style={textStyle}>薄弱科目：{item.weakSubjects.join(' / ') || '-'}</Text>
                <Text style={textStyle}>授课模式：{MODE_LABELS[item.mode] ?? item.mode}</Text>
                {item.minorFlag ? <Text style={mutedStyle}>未成年人档案（已按规则脱敏）</Text> : null}
                <Text style={{ ...mutedStyle, marginTop: '8rpx' }}>档案编号：{item.demandNo}</Text>
                <View style={{ marginTop: '20rpx' }}>
                  <Button
                    type='primary'
                    size='mini'
                    style={{ marginRight: '20rpx' }}
                    onClick={() => openPage(editUrl(item))}
                  >
                    修改档案
                  </Button>
                  <Button
                    size='mini'
                    style={ghostButtonStyle}
                    onClick={() => openPage(buildPageUrl('/pages/parent/matching', { demandNo: item.demandNo }))}
                  >
                    发起匹配
                  </Button>
                </View>
              </View>
            ))
          )}
        </View>
      ) : null}
    </View>
  )
}
