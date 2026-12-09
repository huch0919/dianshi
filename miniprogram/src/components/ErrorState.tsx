/**
 * 错误态组件（T039）：展示原因并提供重试/返回出口。
 * onAction 缺省时回退为返回首页，保证任何失败都不是死胡同（SC-107）。
 */
import { Button, Text, View } from '@tarojs/components'
import { backHome } from '../core/page'
import { cardStyle, cardTitleStyle, errorBannerStyle, mutedStyle } from './ui'

export interface ErrorStateProps {
  /** 错误标题，例如「档案加载失败」 */
  title: string
  /** 具体原因（服务端 message 或网络提示） */
  description?: string
  /** 出口按钮文案，默认「返回首页」 */
  actionText?: string
  /** 出口动作；缺省时回退返回首页 */
  onAction?: () => void
}

export default function ErrorState({ title, description, actionText = '返回首页', onAction }: ErrorStateProps) {
  return (
    <View style={cardStyle}>
      <Text style={cardTitleStyle}>{title}</Text>
      <View style={errorBannerStyle}>
        <Text>{description || '请求失败，请稍后重试'}</Text>
      </View>
      <Text style={mutedStyle}>如果多次失败，可返回首页或联系客服协助处理。</Text>
      <View style={{ marginTop: '28rpx' }}>
        <Button type='primary' size='mini' onClick={onAction ?? backHome}>
          {actionText}
        </Button>
      </View>
    </View>
  )
}
