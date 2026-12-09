/**
 * 家长首页（T028）：名下孩子有效建档概览 + 六个动作入口。
 * 无档案时直接引导建档，绝不出现「缺少需求档案编号」式死胡同（US1-AC1）。
 */
import { useCallback, useEffect, useState } from 'react'
import { Button, Text, View } from '@tarojs/components'
import { listDemands, type DemandSummary } from '../../api/client'
import { cached } from '../../core/cache'
import { buildPageUrl, openPage, requireSession } from '../../core/page'
import EmptyState from '../../components/EmptyState'
import ErrorState from '../../components/ErrorState'
import SosFab from '../../components/SosFab'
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

/** 六个核心动作入口（对应分包页面；缺参数的页面会自行给出选择/返回出口） */
const ACTION_ENTRIES: { label: string; desc: string; path: string }[] = [
  { label: '孩子建档', desc: '新建或修改需求档案', path: '/pages/parent/demand-form' },
  { label: '智能匹配', desc: '按档案推荐合适教师', path: '/pages/parent/matching' },
  { label: '预约试课', desc: '首课低价，先试再定', path: '/pages/parent/trial-booking' },
  { label: '订单/课时包', desc: '购买课时包与查看订单', path: '/pages/parent/order-new' },
  { label: '行程进度', desc: '查看教师出发与到达', path: '/pages/parent/trip' },
  { label: '课程评价', desc: '试课后提交四维评价', path: '/pages/parent/review' },
]

export default function ParentHomePage() {
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [demands, setDemands] = useState<DemandSummary[]>([])

  const load = useCallback(async () => {
    setLoading(true)
    setError('')
    try {
      // T077：首屏档案列表 30 秒内复用缓存，减少页面往返的串行请求（写档后由建档页失效）
      const list = await cached('demands:list', 30_000, () => listDemands())
      setDemands(list)
    } catch (err) {
      setDemands([])
      setError(err instanceof Error ? err.message : '档案加载失败，请稍后重试')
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
      <Text style={pageTitleStyle}>家长首页</Text>
      <Text style={{ ...mutedStyle, marginBottom: '24rpx' }}>
        在这里管理孩子的需求档案，并发起匹配、试课、订单与评价。
      </Text>

      {loading ? (
        <View style={cardStyle}>
          <Text style={textStyle}>正在加载孩子档案…</Text>
        </View>
      ) : null}

      {!loading && error ? (
        <ErrorState title='档案加载失败' description={error} actionText='重试' onAction={load} />
      ) : null}

      {!loading && !error && demands.length === 0 ? (
        <EmptyState
          title='还没有孩子的需求档案'
          description='建档后才能发起匹配、预约试课和购买课时包。现在先为孩子填写一份需求档案。'
          actionText='立即建档'
          onAction={() => openPage('/pages/parent/demand-form')}
        />
      ) : null}

      {!loading && !error && demands.length > 0 ? (
        <View>
          <Text style={cardTitleStyle}>名下孩子（{demands.length}）</Text>
          {demands.map((item) => (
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
                  onClick={() => openPage(buildPageUrl('/pages/parent/matching', { demandNo: item.demandNo }))}
                >
                  用该档案匹配
                </Button>
                <Button
                  size='mini'
                  style={ghostButtonStyle}
                  onClick={() => openPage(buildPageUrl('/pages/parent/demand-form', { demandNo: item.demandNo }))}
                >
                  修改档案
                </Button>
              </View>
            </View>
          ))}
        </View>
      ) : null}

      <Text style={{ ...cardTitleStyle, marginTop: '12rpx' }}>常用入口</Text>
      {ACTION_ENTRIES.map((entry) => (
        <View key={entry.path} style={cardStyle} onClick={() => openPage(entry.path)}>
          <Text style={{ ...textStyle, fontWeight: 600 }}>{entry.label}</Text>
          <Text style={mutedStyle}>{entry.desc}</Text>
        </View>
      ))}

      <Button size='mini' style={{ ...ghostButtonStyle, marginRight: '20rpx' }} onClick={() => openPage('/pages/common/account')}>
        我的账号
      </Button>
      <Button size='mini' style={ghostButtonStyle} onClick={() => openPage('/pages/common/notifications')}>
        消息中心
      </Button>

      {/* T070：家长端核心页一步求助（课次未知时弹窗补齐） */}
      <SosFab role='GUARDIAN' bottom={48} />
    </View>
  )
}
