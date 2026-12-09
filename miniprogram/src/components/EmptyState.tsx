/**
 * 空态组件（T039）：必须带下一步出口。
 * 未传 onAction 时回退为「返回首页」，避免出现无出口死胡同（SC-107）。
 */
import { Button, Text, View } from '@tarojs/components'
import { backHome } from '../core/page'
import { cardStyle, mutedStyle, cardTitleStyle } from './ui'

export interface EmptyStateProps {
  /** 空态标题，例如「还没有孩子的需求档案」 */
  title: string
  /** 补充说明，可选 */
  description?: string
  /** 出口按钮文案，默认「返回首页」 */
  actionText?: string
  /** 出口动作；缺省时回退返回首页 */
  onAction?: () => void
}

export default function EmptyState({ title, description, actionText = '返回首页', onAction }: EmptyStateProps) {
  return (
    <View style={cardStyle}>
      <Text style={cardTitleStyle}>{title}</Text>
      {description ? <Text style={mutedStyle}>{description}</Text> : null}
      <View style={{ marginTop: '28rpx' }}>
        <Button type='primary' size='mini' onClick={onAction ?? backHome}>
          {actionText}
        </Button>
      </View>
    </View>
  )
}
