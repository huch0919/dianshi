/**
 * 家长端页面共用的内联样式（窄屏优先，单位 rpx）。
 * 只放纯样式常量，不引入任何业务逻辑或新依赖。
 */
import type { CSSProperties } from 'react'

/** 页面容器：浅灰底 + 安全留白 */
export const pageStyle: CSSProperties = {
  minHeight: '100vh',
  boxSizing: 'border-box',
  padding: '24rpx 24rpx 56rpx',
  backgroundColor: '#f5f6f8',
}

/** 白色卡片 */
export const cardStyle: CSSProperties = {
  padding: '28rpx',
  borderRadius: '16rpx',
  backgroundColor: '#ffffff',
  boxShadow: '0 2rpx 12rpx rgba(0, 0, 0, 0.04)',
  marginBottom: '24rpx',
}

/** 页面主标题 */
export const pageTitleStyle: CSSProperties = {
  display: 'block',
  fontSize: '40rpx',
  fontWeight: 600,
  color: '#1f2329',
  marginBottom: '12rpx',
}

/** 卡片标题 */
export const cardTitleStyle: CSSProperties = {
  display: 'block',
  fontSize: '32rpx',
  fontWeight: 600,
  color: '#1f2329',
  marginBottom: '16rpx',
}

/** 小标题 */
export const sectionTitleStyle: CSSProperties = {
  display: 'block',
  fontSize: '28rpx',
  fontWeight: 600,
  color: '#1f2329',
  marginBottom: '12rpx',
}

/** 正文 */
export const textStyle: CSSProperties = {
  display: 'block',
  fontSize: '28rpx',
  lineHeight: '42rpx',
  color: '#1f2329',
}

/** 辅助说明 */
export const mutedStyle: CSSProperties = {
  display: 'block',
  fontSize: '24rpx',
  lineHeight: '36rpx',
  color: '#86909c',
}

/** 横向换行容器 */
export const rowStyle: CSSProperties = {
  display: 'flex',
  flexDirection: 'row',
  flexWrap: 'wrap',
  alignItems: 'center',
}

/** 纵向容器 */
export const columnStyle: CSSProperties = {
  display: 'flex',
  flexDirection: 'column',
}

/** 表单字段外层 */
export const fieldStyle: CSSProperties = {
  marginBottom: '24rpx',
}

/** 表单标签 */
export const labelStyle: CSSProperties = {
  display: 'block',
  fontSize: '26rpx',
  color: '#4e5969',
  marginBottom: '8rpx',
}

/** 文本输入框 */
export const inputStyle: CSSProperties = {
  width: '100%',
  boxSizing: 'border-box',
  padding: '16rpx 20rpx',
  fontSize: '28rpx',
  color: '#1f2329',
  backgroundColor: '#f7f8fa',
  borderRadius: '12rpx',
  border: '1rpx solid #e5e6eb',
}

/** 多行输入 */
export const textareaStyle: CSSProperties = {
  ...inputStyle,
  height: '160rpx',
}

/** 可点击选项（未选中） */
export const chipStyle: CSSProperties = {
  padding: '10rpx 24rpx',
  marginRight: '16rpx',
  marginBottom: '16rpx',
  borderRadius: '999rpx',
  border: '1rpx solid #d0d3d9',
  backgroundColor: '#ffffff',
  color: '#4e5969',
  fontSize: '26rpx',
}

/** 可点击选项（已选中） */
export const chipActiveStyle: CSSProperties = {
  ...chipStyle,
  border: '1rpx solid #165dff',
  backgroundColor: '#165dff',
  color: '#ffffff',
}

/** 错误提示条 */
export const errorBannerStyle: CSSProperties = {
  padding: '16rpx 20rpx',
  marginBottom: '20rpx',
  borderRadius: '12rpx',
  backgroundColor: '#fdecec',
  color: '#cb2634',
  fontSize: '26rpx',
  lineHeight: '38rpx',
}

/** 成功提示条 */
export const successBannerStyle: CSSProperties = {
  ...errorBannerStyle,
  backgroundColor: '#e8f7ec',
  color: '#0f8a3d',
}

/** 提醒提示条 */
export const warnBannerStyle: CSSProperties = {
  ...errorBannerStyle,
  backgroundColor: '#fff7e8',
  color: '#b26a00',
}

/** 次要按钮外观 */
export const ghostButtonStyle: CSSProperties = {
  backgroundColor: '#ffffff',
  color: '#165dff',
  border: '1rpx solid #165dff',
}

/** 状态徽标 */
export const badgeStyle: CSSProperties = {
  display: 'inline-block',
  padding: '4rpx 16rpx',
  borderRadius: '999rpx',
  backgroundColor: '#f2f3f5',
  color: '#4e5969',
  fontSize: '22rpx',
}

/** 金额/分数强调 */
export const emphasisStyle: CSSProperties = {
  color: '#165dff',
  fontWeight: 600,
}
